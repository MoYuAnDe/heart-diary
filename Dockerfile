FROM node:24.22.0-bookworm-slim@sha256:91acba91b842bec0bf7ea6f5e09c644c7ccad72c4996ed9616d861d1c7cd60d4 AS build
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates g++ make python3 python3-pip \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /build
COPY backend/package.json backend/package-lock.json ./
# Only the locked SQLite native dependency is built; arbitrary dependency hooks do not run.
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund && npm ls --omit=dev
RUN cd node_modules/better-sqlite3 \
    && node /usr/local/lib/node_modules/npm/node_modules/node-gyp/bin/node-gyp.js rebuild --release --nodedir=/usr/local --force_build=1 \
    && install -d /out/better-sqlite3/build/Release \
    && cp -r lib LICENSE package.json /out/better-sqlite3/ \
    && install -m 0555 build/Release/better_sqlite3.node /out/better-sqlite3/build/Release/
COPY ops/self-hosting/requirements.txt ./
RUN python3 -m pip install --disable-pip-version-check --no-cache-dir --no-compile \
    --only-binary=:all: --require-hashes --target /opt/python -r requirements.txt
# Android SDK Build Tools 35.0.0, Linux amd64. Retain the upstream notice in the image.
ADD --checksum=sha256:bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88 \
    https://dl.google.com/android/repository/build-tools_r35_linux.zip /tmp/android-build-tools.zip
RUN python3 -m zipfile -e /tmp/android-build-tools.zip /tmp/android-build-tools \
    && install -D -m 0555 /tmp/android-build-tools/android-15/aapt2 /out/android-build-tools/aapt2 \
    && install -D -m 0444 /tmp/android-build-tools/android-15/lib/apksigner.jar /out/android-build-tools/lib/apksigner.jar \
    && install -D -m 0444 /tmp/android-build-tools/android-15/NOTICE.txt /out/android-build-tools/NOTICE.txt

FROM debian:bookworm-slim@sha256:734a72b3d6142a71993b4bc580ca01d8ca687f77a2c422d96a961d3376b179bc
RUN apt-get update && apt-get install -y --no-install-recommends age libstdc++6 openjdk-17-jre-headless python3 util-linux \
    && rm -rf /var/lib/apt/lists/* /var/cache/apt/* \
    && install -d -m 0750 -o 10001 -g 20000 /runtime /apk-management \
    && install -d -m 0750 -o 10002 -g 10003 /vault \
    && install -d -m 0750 -o 0 -g 20000 /publication /configuration \
    && install -d -m 0755 /updates /source /instance /backups
COPY --from=build /usr/local/bin/node /usr/local/bin/node
COPY --from=build /opt/python /opt/python
COPY --from=build /out/better-sqlite3 /app/backend/node_modules/better-sqlite3
COPY --from=build /build/node_modules/exifr /app/backend/node_modules/exifr
COPY --from=build /out/android-build-tools/ /opt/android-build-tools/
COPY backend/package.json backend/package-lock.json /app/backend/
COPY backend/src/ /app/backend/src/
COPY admin-web/src/ /app/admin-web/src/
COPY protocol/api-v1.schema.json protocol/entry-v2.schema.json protocol/publication.schema.json \
     protocol/backup-m1.schema.json protocol/backup-m2.schema.json /app/protocol/
COPY ops/self-hosting/*.mjs /app/ops/self-hosting/
ENV NODE_ENV=production PYTHONPATH=/opt/python PYTHONDONTWRITEBYTECODE=1 \
    M1_PUBLICATION_MODE=managed M1_API_HOST=0.0.0.0 M1_API_PORT=8080
WORKDIR /app
ARG SOURCE_REVISION=unknown
LABEL org.opencontainers.image.title="Heart Diary" org.opencontainers.image.revision=$SOURCE_REVISION
EXPOSE 8080
USER 10001:20000
RUN /opt/android-build-tools/aapt2 version && java -jar /opt/android-build-tools/lib/apksigner.jar version
ENTRYPOINT ["node", "/app/ops/self-hosting/start.mjs"]
