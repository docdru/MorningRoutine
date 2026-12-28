# syntax=docker/dockerfile:1
# The server with its admin page. The tablet app is built by .github/workflows/build.yml.

FROM node:26-alpine AS admin
WORKDIR /src/admin
RUN npm install -g corepack@latest && corepack enable
COPY admin/package.json admin/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY admin/ ./
COPY server/src/morningserver/watch_icons.json /src/server/src/morningserver/
RUN pnpm build

FROM python:3.12-slim AS builder
COPY --from=ghcr.io/astral-sh/uv:latest /uv /usr/local/bin/uv
ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy UV_PYTHON_DOWNLOADS=never
WORKDIR /app
COPY server/pyproject.toml server/uv.lock server/README.md ./
COPY server/src ./src
RUN uv sync --frozen --no-dev

FROM python:3.12-slim
# The UID/GID only matter for the files in the data volume; compose can override them.
RUN groupadd --system --gid 10001 morning \
    && useradd --system --uid 10001 --gid morning --home /app morning \
    && mkdir -p /data && chown morning:morning /data
WORKDIR /app
COPY --from=builder /app/.venv /app/.venv
COPY --from=builder /app/src /app/src
COPY --from=admin /src/admin/dist /app/admin-dist

ARG MORNINGSERVER_VERSION=dev
ENV MORNINGSERVER_VERSION=$MORNINGSERVER_VERSION \
    PATH="/app/.venv/bin:$PATH" \
    PYTHONUNBUFFERED=1 \
    DATA_DIR=/data \
    ADMIN_DIST=/app/admin-dist \
    PORT=8080
VOLUME ["/data"]
EXPOSE 8080
USER morning
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8080/healthz', timeout=4).status == 200 else 1)"
CMD ["morningserver"]
