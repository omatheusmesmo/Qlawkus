FROM debian:trixie-slim

ARG MAVEN_VERSION=3.9.9

RUN set -eu; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        build-essential \
        ca-certificates \
        curl \
        fontconfig \
        git \
        gnupg \
        jq \
        libfreetype6 \
        openjdk-25-jdk-headless \
        python3 \
        python3-pip \
        python3-venv \
        ripgrep \
        sudo \
        util-linux \
        zlib1g; \
    curl -fsSL "https://archive.apache.org/dist/maven/maven-3/${MAVEN_VERSION}/binaries/apache-maven-${MAVEN_VERSION}-bin.tar.gz" -o /tmp/maven.tar.gz; \
    curl -fsSL "https://archive.apache.org/dist/maven/maven-3/${MAVEN_VERSION}/binaries/apache-maven-${MAVEN_VERSION}-bin.tar.gz.sha512" -o /tmp/maven.tar.gz.sha512; \
    echo "$(awk '{print $1}' /tmp/maven.tar.gz.sha512)  /tmp/maven.tar.gz" | sha512sum -c -; \
    mkdir -p /opt/maven; \
    tar -xzf /tmp/maven.tar.gz -C /opt/maven --strip-components=1; \
    ln -sfn /opt/maven/bin/mvn /usr/local/bin/mvn; \
    rm -f /tmp/maven.tar.gz /tmp/maven.tar.gz.sha512; \
    install -dm 755 /etc/apt/keyrings; \
    curl -fsSL https://mise.jdx.dev/gpg-key.pub | gpg --dearmor -o /etc/apt/keyrings/mise-archive-keyring.gpg; \
    echo "deb [signed-by=/etc/apt/keyrings/mise-archive-keyring.gpg arch=$(dpkg --print-architecture)] https://mise.jdx.dev/deb stable main" > /etc/apt/sources.list.d/mise.list; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends mise; \
    ln -sfn "/usr/lib/jvm/java-25-openjdk-$(dpkg --print-architecture)" /usr/lib/jvm/java-25; \
    rm -rf /var/lib/apt/lists/*

ENV JAVA_HOME=/usr/lib/jvm/java-25

RUN printf '[global]\nbreak-system-packages = true\n' > /etc/pip.conf \
    && printf 'prefix=${HOME}/.npm-global\n' > /etc/npmrc \
    && cat <<'EOF' > /etc/profile.d/qlawkus-tools.sh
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
