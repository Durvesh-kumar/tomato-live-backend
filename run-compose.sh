#!/usr/bin/env bash
set -euo pipefail

COMPOSE_FILE="docker-compose.yaml"
ENV_FILE=".env"
ACTION="${1:-up}"

GREEN="\033[1;32m"
RED="\033[1;31m"
YELLOW="\033[1;33m"
CYAN="\033[1;36m"
RESET="\033[0m"

if [ ! -f "$COMPOSE_FILE" ]; then
  echo -e "${RED}⛔ Error: $COMPOSE_FILE not found in $(pwd)${RESET}"
  exit 1
fi

if [ ! -f "$ENV_FILE" ]; then
  echo -e "${RED}⛔ Error: $ENV_FILE not found! Create .env before starting containers.${RESET}"
  exit 1
fi

case "$ACTION" in
  up|start)
    echo -e "${GREEN}▶️ Starting services using $COMPOSE_FILE with $ENV_FILE...${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --remove-orphans
    echo -e "${CYAN}📊 Container Status:${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" ps -a
    ;;
  down|stop)
    echo -e "${RED}⏹️ Stopping services (volumes remain intact)...${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" down
    echo -e "${GREEN}✅ Services stopped cleanly.${RESET}"
    ;;
  restart)
    echo -e "${YELLOW}🔁 Restarting services...${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" down
    echo -e "${GREEN}▶️ Starting services again...${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --remove-orphans
    echo -e "${CYAN}📊 Container Status:${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" ps -a
    ;;
  logs)
    SERVICE="${2:-}"
    echo -e "${CYAN}📜 Streaming live logs...${RESET}"
    if [ -n "$SERVICE" ]; then
      docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" logs -f --tail=100 "$SERVICE"
    else
      docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" logs -f --tail=100
    fi
    ;;
  crash)
    SERVICE="${2:-}"
    echo -e "${RED}💥 Crash Report (Container, Image, Exit Code & Reason):${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" ps -a

    CONTAINERS=$(docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" ps -aq ${SERVICE:+"$SERVICE"})
    if [ -n "$CONTAINERS" ]; then
      for cid in $CONTAINERS; do
        docker inspect --format \
          "🔹 Container: {{.Name}} | Image: {{.Config.Image}} | State: {{.State.Status}} | ExitCode: {{.State.ExitCode}} | OOMKilled: {{.State.OOMKilled}} | Error: {{.State.Error}}" \
          "$cid"
      done
    fi

    echo -e "${YELLOW}📄 Last Logs (Root Cause Details):${RESET}"
    if [ -n "$SERVICE" ]; then
      docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" logs --tail=150 "$SERVICE"
    else
      docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" logs --tail=150
    fi
    ;;
  ps|status)
    echo -e "${CYAN}📊 Container Status:${RESET}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" ps -a
    ;;
  *)
    echo -e "${YELLOW}ℹ️ Usage: $0 {up|down|restart|logs [service]|crash [service]|ps}${RESET}"
    exit 1
    ;;
esac