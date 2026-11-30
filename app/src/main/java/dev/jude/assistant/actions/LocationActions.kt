package dev.jude.assistant.actions

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import dev.jude.assistant.platform.CapabilityState
import dev.jude.contracts.LocationArgs
import dev.jude.contracts.LocationResult
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt


/**
 * Where the phone is: the freshest last-known fix, or one fresh fix when that is stale, plus a
 * reverse-geocoded address. Every wait is bounded, so a slow GPS or geocoder cannot hang the MCP
 * call.
 */
class LocationActions(context: Context) {

    private val context = context.applicationContext

    fun location(args: LocationArgs): ActionResult {
        val highAccuracy = args.highAccuracy
        if (!CapabilityState.locationGranted(context)) return permissionMissing()
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return ActionResult(
                false,
                "Location service is not available on this phone.",
                LocationResult(available = false),
            )
        val enabled = try {
            manager.getProviders(true)
        } catch (_: SecurityException) {
            return permissionMissing()
        } catch (
            // LocationManager throws vendor runtime exceptions besides SecurityException.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            return ActionResult(
                false,
                "Could not read the location providers: ${expected.message}",
                LocationResult(available = false),
            )
        }
        // Approximate permission cannot use GPS; network and passive providers still answer.
        val usable = if (CapabilityState.fineLocationGranted(context)) {
            enabled
        } else {
            enabled.filterNot { it.equals(LocationManager.GPS_PROVIDER, ignoreCase = true) }
        }
        val providers = LocationReport.orderedProviders(usable, highAccuracy)
        providerProblem(enabled, usable)?.let { return it }
        val lastKnown = lastKnownFixes(manager, providers) ?: return permissionMissing()

        val now = System.currentTimeMillis()
        var chosen = LocationReport.chooseLastKnown(lastKnown, highAccuracy)
        var fromFreshRequest = false
        val previous = chosen
        val previousAge = previous?.let { LocationReport.fixAgeMs(it.timeMs, now) }
        if (previous == null || (previousAge != null && LocationReport.needsFreshFix(previousAge))) {
            val requestedProvider = providers.first()
            val fresh = requestSingleFix(
                manager,
                requestedProvider,
                LocationReport.FRESH_FIX_TIMEOUT_MS,
            )
            if (fresh != null && fresh.time > 0L) {
                val candidate = fresh.toCandidate(requestedProvider)
                if (previous == null || candidate.timeMs > previous.timeMs) {
                    chosen = candidate
                    fromFreshRequest = true
                }
            }
        }

        val best = chosen ?: return ActionResult(
            false,
            "Location is unavailable: no fix from ${providers.joinToString(", ")}. " +
                "Move somewhere with a clearer view of the sky or check that Location is on, then try again.",
            LocationResult(
                available = false,
                highAccuracy = highAccuracy,
                providers = providers,
            ),
        )

        val ageMs = LocationReport.fixAgeMs(best.timeMs, System.currentTimeMillis())
        val address = reverseGeocode(best.latitude, best.longitude)
        val fix = LocationReport.Fix(
            latitude = best.latitude,
            longitude = best.longitude,
            accuracyMetres = best.accuracyMetres,
            provider = best.provider,
            ageMs = ageMs,
            address = address,
        )
        val data = LocationResult(
            available = true,
            latitude = LocationReport.roundedCoordinate(best.latitude),
            longitude = LocationReport.roundedCoordinate(best.longitude),
            accuracyMeters = if (best.accuracyMetres > 0f) best.accuracyMetres.roundToInt() else null,
            provider = LocationReport.providerLabel(best.provider),
            fixAgeSeconds = ageMs / 1_000L,
            fixTime = best.timeMs,
            fresh = LocationReport.isFresh(ageMs),
            fromFreshRequest = fromFreshRequest,
            address = address,
            addressAvailable = address != null,
            highAccuracy = highAccuracy,
        )
        return ActionResult(true, LocationReport.describe(fix), data)
    }

    private fun permissionMissing(): ActionResult = ActionResult(
        false,
        "Location permission is missing. Open Jude settings, Actions, Access, and grant Location.",
        LocationResult(available = false, permission = false),
    )

    /** Why no provider can answer, or null when at least one usable provider is enabled. */
    private fun providerProblem(enabled: List<String>, usable: List<String>): ActionResult? {
        if (enabled.isEmpty()) {
            return ActionResult(
                false,
                "Location is turned off. Turn it on in Android settings, then try again.",
                LocationResult(available = false, locationEnabled = false),
            )
        }
        if (usable.isEmpty()) {
            return ActionResult(
                false,
                "Precise location is not granted, and no approximate provider is enabled. " +
                    "Open Jude settings, Actions, Access, and allow precise location.",
                LocationResult(available = false, permission = true, precise = false),
            )
        }
        return null
    }

    /** Every provider's last fix, or null when reading them needs the permission we do not have. */
    private fun lastKnownFixes(
        manager: LocationManager,
        providers: List<String>,
    ): List<LocationReport.Candidate>? {
        val fixes = ArrayList<LocationReport.Candidate>()
        for (provider in providers) {
            val last = try {
                manager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                null
            }
            if (last != null && last.time > 0L) fixes.add(last.toCandidate(provider))
        }
        return fixes
    }

    private fun Location.toCandidate(fallbackProvider: String): LocationReport.Candidate =
        LocationReport.Candidate(
            latitude = latitude,
            longitude = longitude,
            accuracyMetres = if (hasAccuracy()) accuracy else 0f,
            timeMs = time,
            provider = provider?.takeIf { it.isNotBlank() } ?: fallbackProvider,
        )

    /**
     * One bounded update from one provider. Cancelling the signal in `finally` makes the request
     * stop even when the callback never answers.
     */
    private fun requestSingleFix(
        manager: LocationManager,
        provider: String,
        timeoutMs: Long,
    ): Location? {
        val signal = CancellationSignal()
        val latch = CountDownLatch(1)
        val result = AtomicReference<Location?>(null)
        val executor = Executors.newSingleThreadExecutor()
        return try {
            manager.getCurrentLocation(provider, signal, executor) { location ->
                result.set(location)
                latch.countDown()
            }
            if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result.get() else null
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            signal.cancel()
            executor.shutdownNow()
        }
    }

    /**
     * Street address for the fix. Geocoding is best-effort: a missing service, a network failure,
     * or a slow provider returns null and never fails the action.
     */
    private fun reverseGeocode(latitude: Double, longitude: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = try {
            Geocoder(context, Locale.getDefault())
        } catch (_: Exception) {
            return null
        }
        val latch = CountDownLatch(1)
        val result = AtomicReference<List<Address>?>(null)
        return try {
            geocoder.getFromLocation(latitude, longitude, 1) { addresses ->
                result.set(addresses)
                latch.countDown()
            }
            if (latch.await(GEOCODE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                result.get()?.firstOrNull()?.let { addressText(it) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun addressText(address: Address): String? {
        val line = address.getAddressLine(0)?.trim().orEmpty()
        if (line.isNotEmpty()) return line
        val parts = listOfNotNull(
            address.thoroughfare,
            address.locality,
            address.adminArea,
            address.countryName,
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return parts.joinToString(", ").ifEmpty { null }
    }

    private companion object {
        private const val GEOCODE_TIMEOUT_MS = 4_000L
    }
}
