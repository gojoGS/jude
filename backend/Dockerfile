# syntax=docker/dockerfile:1

# Build context is the repository root:
#   docker build -f backend/Dockerfile -t jude-backend .
#
# The backend supervises `opencode serve` as a child process and talks to it over loopback,
# so the runtime image carries both the JVM distribution and the OpenCode CLI.

FROM gradle:9-jdk21 AS build
USER gradle
WORKDIR /home/gradle/src
COPY --chown=gradle:gradle gradle.properties build.gradle.kts settings.gradle.kts ./
COPY --chown=gradle:gradle contracts ./contracts
COPY --chown=gradle:gradle backend ./backend
# Detekt reads its config and baseline from here even though :server:installDist never runs it.
COPY --chown=gradle:gradle config ./config
# The Android module needs the SDK and is not part of this image; drop it before configuration.
# :patterns is a build-time analyzer for the app only, so its module is dropped with it.
RUN sed -i '/include(":app")/d' settings.gradle.kts \
 && sed -i '/include(":patterns")/d' settings.gradle.kts \
 && sed -i '/com.android.application/d' build.gradle.kts \
 && gradle --no-daemon --console=plain -Dorg.gradle.jvmargs="-Xmx1536m -XX:MaxMetaspaceSize=512m" :server:installDist

# The published CLI is a single Bun-compiled binary; no Node runtime needed in the image.
FROM node:22-bookworm-slim AS opencode
ARG OPENCODE_VERSION=2.3.2
WORKDIR /tmp
RUN npm pack "@opencode/cli-linux-x64@${OPENCODE_VERSION}" \
 && tar -xzf "opencode-cli-linux-x64-${OPENCODE_VERSION}.tgz"

FROM eclipse-temurin:21-jre

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl git ripgrep \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --create-home --uid 1001 --shell /bin/bash jude

COPY --from=opencode /tmp/package/bin/opencode /usr/local/bin/opencode
RUN chmod 0755 /usr/local/bin/opencode && opencode --version

COPY --from=build /home/gradle/src/backend/build/install/server /app

USER jude
WORKDIR /home/jude
ENV HOME=/home/jude
EXPOSE 8787
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8787/health >/dev/null || exit 1
ENTRYPOINT ["/app/bin/server"]
