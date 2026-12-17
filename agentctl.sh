#!/usr/bin/env bash
#
# Spring Agent Kit 服务管理脚本（Demo 应用）
#
# 用法: ./agentctl.sh {start|stop|restart|status|logs}
#
#   start    构建并后台启动服务（SKIP_BUILD=1 ./agentctl.sh start 可跳过构建）
#   stop     停止服务
#   restart  重启服务（会重新构建）
#   status   查看运行状态
#   logs     实时查看日志（Ctrl+C 退出，不影响服务）
#
# 模型配置写在项目根目录的 .env 文件里（参考 .env.example），脚本会自动加载。

set -uo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RUN_DIR="$ROOT_DIR/.run"
PID_FILE="$RUN_DIR/demo.pid"
LOG_FILE="$RUN_DIR/demo.log"
BUILD_LOG="$RUN_DIR/build.log"
DEMO_DIR="$ROOT_DIR/samples/spring-agent-kit-demo"
JAR_FILE="$DEMO_DIR/target/spring-agent-kit-demo-0.1.0-SNAPSHOT.jar"

# 加载 .env
if [[ -f "$ROOT_DIR/.env" ]]; then
    set -a
    # shellcheck disable=SC1091
    source "$ROOT_DIR/.env"
    set +a
fi

PORT="${SERVER_PORT:-${PORT:-8080}}"

# 定位 JDK 17 与 Maven
if [[ -z "${JAVA_HOME:-}" ]] || [[ ! -x "${JAVA_HOME}/bin/java" ]]; then
    JAVA_HOME="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
    export JAVA_HOME
fi
MVN="$(command -v mvn 2>/dev/null || true)"
if [[ -z "$MVN" && -x /opt/homebrew/bin/mvn ]]; then
    MVN="/opt/homebrew/bin/mvn"
fi

info() { printf '==> %s\n' "$*"; }
err()  { printf '错误: %s\n' "$*" >&2; }

read_ui_path() {
    local file="$1"
    [[ -f "$file" ]] || return 0
    awk '
        /^[[:space:]]*#/ || /^[[:space:]]*$/ { next }
        /^spring-agent-kit:[[:space:]]*(#.*)?$/ { root=1; ui=0; next }
        /^[^[:space:]]/ { root=0; ui=0 }
        root && /^[[:space:]]+ui:[[:space:]]*(#.*)?$/ { ui=1; next }
        root && ui && /^[[:space:]]+path:[[:space:]]*/ {
            line=$0
            sub(/^[[:space:]]*path:[[:space:]]*/, "", line)
            sub(/[[:space:]]+#.*$/, "", line)
            sub(/^#.*$/, "", line)
            gsub(/^[[:space:]]+|[[:space:]]+$/, "", line)
            if ((substr(line, 1, 1) == "\"" && substr(line, length(line), 1) == "\"") ||
                (substr(line, 1, 1) == "\047" && substr(line, length(line), 1) == "\047")) {
                line = substr(line, 2, length(line) - 2)
            }
            print line
            exit
        }
    ' "$file"
}

normalize_path() {
    local path="$1"
    path="$(printf '%s' "$path" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')"
    if [[ -z "$path" ]]; then
        return 0
    fi
    [[ "$path" == /* ]] || path="/$path"
    while [[ "$path" != "/" && "$path" == */ ]]; do
        path="${path%/}"
    done
    printf '%s' "$path"
}

CONFIG_UI_PATH="$(read_ui_path "$DEMO_DIR/src/main/resources/application.yml")"
RAW_UI_PATH="${SPRING_AGENT_KIT_UI_PATH:-${UI_PATH:-$CONFIG_UI_PATH}}"
[[ -n "$RAW_UI_PATH" ]] || RAW_UI_PATH="/agent"
UI_PATH="$(normalize_path "$RAW_UI_PATH")"
if [[ ! "$UI_PATH" =~ ^(/[a-zA-Z0-9_-]+)+$ ]]; then
    err "无效的 spring-agent-kit.ui.path（或 SPRING_AGENT_KIT_UI_PATH）: $RAW_UI_PATH"
    exit 1
fi

CONTEXT_PATH="$(normalize_path "${SERVER_SERVLET_CONTEXT_PATH:-}")"
if [[ "$CONTEXT_PATH" == "/" ]]; then
    CONTEXT_PATH=""
fi
if [[ -n "$CONTEXT_PATH" && ! "$CONTEXT_PATH" =~ ^(/[a-zA-Z0-9_-]+)+$ ]]; then
    err "无效的 SERVER_SERVLET_CONTEXT_PATH: $SERVER_SERVLET_CONTEXT_PATH"
    exit 1
fi
URL="http://localhost:${PORT}${CONTEXT_PATH}${UI_PATH}"

running_pid() {
    [[ -f "$PID_FILE" && ! -L "$PID_FILE" ]] || return 1
    local number
    number="$(cat "$PID_FILE")"
    [[ "$number" =~ ^[1-9][0-9]{0,8}$ ]] && (( number > 1 )) &&
        kill -0 "$number" 2>/dev/null &&
        [[ "$(ps -p "$number" -o command=)" == *" -jar $JAR_FILE "* ]] &&
        printf '%s' "$number"
}

require_toolchain() {
    if [[ -z "${JAVA_HOME:-}" || ! -x "${JAVA_HOME}/bin/java" ]]; then
        err "未找到 JDK 17，请确认已安装 Temurin 17 并执行过 source ~/.zshrc"
        exit 1
    fi
    if [[ -z "$MVN" ]]; then
        err "未找到 mvn，请确认已安装 Maven（brew install maven）"
        exit 1
    fi
}

build() {
    mkdir -p "$RUN_DIR"
    info "构建中（mvn -DskipTests package）..."
    if ! (cd "$ROOT_DIR" && "$MVN" -B -q -DskipTests -pl samples/spring-agent-kit-demo -am package > "$BUILD_LOG" 2>&1); then
        err "构建失败，最后 30 行输出："
        tail -n 30 "$BUILD_LOG" >&2
        exit 1
    fi
    if [[ ! -f "$JAR_FILE" ]]; then
        err "构建完成但未找到产物: $JAR_FILE"
        exit 1
    fi
}

start() {
    require_toolchain

    local pid
    if pid="$(running_pid)"; then
        info "服务已在运行（PID ${pid}）: $URL"
        return 0
    fi

    if [[ "${SKIP_BUILD:-0}" == "1" && -f "$JAR_FILE" ]]; then
        info "跳过构建（SKIP_BUILD=1）"
    else
        build
    fi

    mkdir -p "$RUN_DIR"
    if [[ -L "$PID_FILE" ]]; then
        err "拒绝写入符号链接: $PID_FILE"
        exit 1
    fi
    info "启动服务，端口 ${PORT} ..."
    (
        cd "$DEMO_DIR" || exit 1
        nohup "$JAVA_HOME/bin/java" -jar "$JAR_FILE" --server.port="$PORT" > "$LOG_FILE" 2>&1 &
        echo $! > "$PID_FILE"
    )
    local pid
    pid="$(cat "$PID_FILE")"

    # 等待就绪（最多 60 秒）
    for _ in $(seq 1 60); do
        if ! kill -0 "$pid" 2>/dev/null; then
            err "服务进程提前退出，最后 30 行日志："
            tail -n 30 "$LOG_FILE" >&2
            : > "$PID_FILE"
            exit 1
        fi
        if curl -fsS -o /dev/null --max-time 2 "$URL" 2>/dev/null; then
            info "启动成功（PID ${pid}）"
            echo "    页面: $URL"
            echo "    日志: $LOG_FILE"
            return 0
        fi
        sleep 1
    done

    err "等待服务就绪超时（60 秒），请查看日志: $LOG_FILE"
    exit 1
}

stop() {
    local pid
    if ! pid="$(running_pid)"; then
        info "服务未运行"
        return 0
    fi

    info "停止服务（PID ${pid}）..."
    kill "$pid" 2>/dev/null || true
    for _ in $(seq 1 15); do
        kill -0 "$pid" 2>/dev/null || break
        sleep 1
    done
    if kill -0 "$pid" 2>/dev/null; then
        info "进程未在 15 秒内退出，强制结束"
        kill -9 "$pid" 2>/dev/null || true
    fi
    : > "$PID_FILE"
    info "已停止"
}

status() {
    local pid
    if pid="$(running_pid)"; then
        local code
        code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$URL" 2>/dev/null || true)"
        info "运行中（PID ${pid}）"
        echo "    页面: $URL  (HTTP ${code:-无响应})"
        echo "    日志: $LOG_FILE"
    else
        info "未运行"
        return 1
    fi
}

logs() {
    if [[ ! -f "$LOG_FILE" ]]; then
        info "暂无日志文件: $LOG_FILE"
        return 0
    fi
    info "日志: ${LOG_FILE}（Ctrl+C 退出查看，不影响服务）"
    tail -n 100 -f "$LOG_FILE"
}

usage() {
    sed -n '3,14p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

case "${1:-}" in
    start)   start ;;
    stop)    stop ;;
    restart) stop; start ;;
    status)  status ;;
    logs)    logs ;;
    *)       usage; exit 1 ;;
esac
