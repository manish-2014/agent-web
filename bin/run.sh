#!/usr/bin/env bash
set -euo pipefail

app_home="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
jar_path="${APP_JAR:-$app_home/target/agent-web-standalone.jar}"

default_config_primary="$app_home/config/config.yaml"
default_config_fallback="$app_home/bin/config/config.yaml"
default_log4j_primary="$app_home/config/log4j2.xml"
default_log4j_fallback="$app_home/bin/config/log4j2.xml"
log_dir="${LOG_DIR:-$app_home/logs}"
log_file="${LOG_FILE:-$log_dir/agent-web.out}"

mkdir -p "$log_dir"

if [[ ! -f "$jar_path" ]]; then
  echo "Jar not found: $jar_path" >&2
  exit 1
fi

if [[ -z "${MCP_CONFIG:-}" ]]; then
  if [[ -f "$default_config_primary" ]]; then
    export MCP_CONFIG="$default_config_primary"
  elif [[ -f "$default_config_fallback" ]]; then
    export MCP_CONFIG="$default_config_fallback"
  fi
fi

if [[ -z "${LOG4J_CONFIGURATION_FILE:-}" ]]; then
  if [[ -f "$default_log4j_primary" ]]; then
    export LOG4J_CONFIGURATION_FILE="$default_log4j_primary"
  elif [[ -f "$default_log4j_fallback" ]]; then
    export LOG4J_CONFIGURATION_FILE="$default_log4j_fallback"
  fi
fi

if [[ -z "${AGENT_WEB_PORT:-}" ]]; then
  export AGENT_WEB_PORT="${PORT:-8061}"
fi

if [[ -z "${AGENT_WEB_BIND:-}" ]]; then
  export AGENT_WEB_BIND="0.0.0.0"
fi

cd "$app_home"
exec java ${JAVA_OPTS:-} -jar "$jar_path" >>"$log_file" 2>&1
