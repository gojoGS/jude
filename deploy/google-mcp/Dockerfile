# Google Workspace MCP sidecar for the Jude backend stack.
# Runs workspace-mcp over streamable HTTP with the existing single-user OAuth credentials,
# so OpenCode can connect to it as a remote MCP server.

FROM python:3.13-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    WORKSPACE_MCP_TRANSPORT=streamable-http \
    WORKSPACE_MCP_HOST=0.0.0.0 \
    WORKSPACE_MCP_PORT=8000 \
    WORKSPACE_EXTERNAL_URL=http://google-mcp:8000 \
    WORKSPACE_MCP_CREDENTIALS_DIR=/data/credentials \
    GOOGLE_CLIENT_SECRET_PATH=/data/client_secret.json

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && pip install "workspace-mcp==2.6.0" \
 && useradd --create-home --uid 1001 mcp \
 && mkdir -p /data/credentials \
 && chown -R mcp:mcp /data

USER mcp
WORKDIR /home/mcp
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=10s --start-period=40s --retries=3 \
    CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8000/health').status == 200 else 1)"
ENTRYPOINT ["workspace-mcp", "--transport", "streamable-http"]
CMD ["--tool-tier", "core", "--tools", "gmail", "drive", "calendar", "docs", "sheets", "slides", "tasks", "contacts", "forms"]
