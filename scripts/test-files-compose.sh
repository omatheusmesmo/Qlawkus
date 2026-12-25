#!/usr/bin/env bash
# Render both image variants without a Docker daemon or the owner's .env.
set -euo pipefail
cd "$(dirname "$0")/.."

config() {
    env -i PATH="$PATH" HOME="$HOME" LLM_API_KEY=dummy "$@" \
        docker compose --env-file /dev/null -f docker-compose.yml -f docker-compose.image.yml \
        -f docker-compose.files.yml --profile native config --no-env-resolution --format json
}

config | jq -e 'all(.services.qlawkus, .services["qlawkus-native"];
    .environment |
    .QLAWKUS_COGNITION_BACKEND == "markdown" and
    .QUARKUS_DATASOURCE_JDBC_URL == "" and
    .QLAWKUS_MODEL_FALLBACK_ENABLED == "false" and
    .QLAWKUS_WEB_SEARCH_ENABLED == "false" and
    .QLAWKUS_SELF_OBSERVE_ENABLED == "false" and
    .QUARKUS_OTEL_SDK_DISABLED == "true" and
    .QLAWKUS_CONSOLE_GRAFANA_URL == "")'

config QLAWKUS_MODEL_FALLBACK_ENABLED=true OLLAMA_FALLBACK_BASE_URL=http://model.example \
       QLAWKUS_WEB_SEARCH_ENABLED=true QLAWKUS_WEB_SEARCH_BASE_URL=https://search.example \
       QLAWKUS_SELF_OBSERVE_ENABLED=true QLAWKUS_SELF_OBSERVE_PROMETHEUS_URL=https://metrics.example \
       QUARKUS_OTEL_SDK_DISABLED=false QUARKUS_OTEL_EXPORTER_OTLP_ENDPOINT=https://collector.example \
       QLAWKUS_CONSOLE_GRAFANA_URL=https://dashboards.example |
jq -e 'all(.services.qlawkus, .services["qlawkus-native"];
    .environment |
    .QLAWKUS_MODEL_FALLBACK_ENABLED == "true" and
    .OLLAMA_FALLBACK_BASE_URL == "http://model.example" and
    .QLAWKUS_WEB_SEARCH_ENABLED == "true" and
    .QLAWKUS_WEB_SEARCH_BASE_URL == "https://search.example" and
    .QLAWKUS_SELF_OBSERVE_ENABLED == "true" and
    .QLAWKUS_SELF_OBSERVE_PROMETHEUS_URL == "https://metrics.example" and
    .QLAWKUS_SELF_OBSERVE_LOKI_URL == "" and .QLAWKUS_SELF_OBSERVE_TEMPO_URL == "" and
    .QUARKUS_OTEL_SDK_DISABLED == "false" and
    .QUARKUS_OTEL_EXPORTER_OTLP_ENDPOINT == "https://collector.example" and
    .QLAWKUS_CONSOLE_GRAFANA_URL == "https://dashboards.example")'
