# Two images from one file. "slim" holds what the agent process and its run-as launcher need, plus mise
# to add toolchains on demand. "full" is the developer base, and the last stage, so it is what a build
# with no target gets. Maven and Node.js come from their official images, which Dependabot keeps current;
# the devcontainer feature for Node.js left its downloads and caches in the layer.
FROM maven:3.10.3-eclipse-temurin-25 AS maven

FROM node:26-trixie-slim AS node

FROM debian:trixie-slim AS slim

RUN set -eu; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        bc \
        ca-certificates \
        curl \
        fontconfig \
        git \
        jq \
        libatomic1 \
        libfreetype6 \
        libstdc++6 \
        nftables \
        ripgrep \
        sudo \
        util-linux \
        zlib1g; \
    install -dm 755 /etc/apt/keyrings; \
    curl -fsSL --connect-timeout 20 --retry 5 --retry-all-errors https://mise.jdx.dev/gpg-key.pub -o /etc/apt/keyrings/mise-archive-keyring.asc; \
    echo "deb [signed-by=/etc/apt/keyrings/mise-archive-keyring.asc arch=$(dpkg --print-architecture)] https://mise.jdx.dev/deb stable main" > /etc/apt/sources.list.d/mise.list; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends mise; \
    rm -rf /var/lib/apt/lists/*

RUN printf '[global]\nbreak-system-packages = true\n' > /etc/pip.conf \
    && printf 'prefix=${HOME}/.npm-global\n' > /etc/npmrc

# mise takes Maven from archive.apache.org, which is often slow or down. Maven Central has the same files.
RUN install -d /etc/mise && cat <<'EOF' > /etc/mise/config.toml
[settings.url_replacements]
'regex:^https://archive\.apache\.org/dist/maven/maven-\d+/([^/]+)/binaries/' = 'https://repo1.maven.org/maven2/org/apache/maven/apache-maven/$1/'
EOF

RUN cat <<'EOF' > /etc/profile.d/qlawkus-tools.sh
if [ -n "${HOME:-}" ]; then
    export MISE_DATA_DIR="${HOME}/.local/share/mise"
    export MISE_CONFIG_DIR="${HOME}/.config/mise"
    export MISE_CACHE_DIR="${HOME}/.cache/mise"
    export MISE_STATE_DIR="${HOME}/.local/state/mise"
    export NPM_CONFIG_PREFIX="${HOME}/.npm-global"
    case ":${PATH}:" in
        *":${HOME}/.local/share/mise/shims:"*) ;;
        *) PATH="${HOME}/.local/share/mise/shims:${HOME}/.local/bin:${HOME}/.npm-global/bin:${PATH}" ;;
    esac
    export PATH
fi
EOF

FROM slim AS full

COPY --from=maven /usr/share/maven /opt/maven
COPY --from=node /usr/local/bin/node /usr/local/bin/
COPY --from=node /usr/local/include/node /usr/local/include/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules

RUN set -eu; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        build-essential \
        gnupg \
        openjdk-25-jdk-headless \
        python3 \
        python3-pip \
        python3-venv; \
    ln -sfn /opt/maven/bin/mvn /usr/local/bin/mvn; \
    ln -sfn "/usr/lib/jvm/java-25-openjdk-$(dpkg --print-architecture)" /usr/lib/jvm/java-25; \
    rm -rf /var/lib/apt/lists/*

RUN set -eu; \
    ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm; \
    ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx; \
    npm install --global --prefix /usr/local --cache /tmp/npm pnpm yarn; \
    install -d /usr/local/etc; \
    ln -s /etc/npmrc /usr/local/etc/npmrc; \
    rm -rf /tmp/npm /tmp/node-compile-cache /root/.npm

ENV JAVA_HOME=/usr/lib/jvm/java-25
