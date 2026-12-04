#!/usr/bin/env bash
# Despliegue / actualizacion de API-ARENA en el servidor.
#
# Uso:
#   ./deploy/deploy.sh           # git pull + build + up
#   ./deploy/deploy.sh --no-pull # solo build + up (si ya hiciste pull a mano)
#   ./deploy/deploy.sh --pull-only
#
# NPM (Nginx Proxy Manager) y los certificados SSL NO se tocan: este script
# solo actualiza los contenedores de la app. El proxy sigue enrutando igual.
#
# Debe ejecutarse desde la raiz del repo.

set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_ROOT"

DO_PULL=1
DO_DEPLOY=1

for arg in "$@"; do
    case "$arg" in
        --no-pull)    DO_PULL=0 ;;
        --pull-only)  DO_DEPLOY=0 ;;
        -h|--help)
            grep '^#' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "Opcion desconocida: $arg" >&2
            exit 1
            ;;
    esac
done

if [[ ! -f .env ]]; then
    echo "ERROR: falta .env en la raiz." >&2
    exit 1
fi

# Sin la linea, compose no crea Alertmanager (su secret no tiene variable). Con
# un valor que no es un token, las alertas saldrian hacia ntfy y moririan con 401.
if ! grep -q '^ALERTMANAGER_NTFY_TOKEN=' .env; then
    echo "ERROR: falta ALERTMANAGER_NTFY_TOKEN en .env (vacia = alertas apagadas; ver .env.example)." >&2
    exit 1
fi
if grep -q '^ALERTMANAGER_NTFY_TOKEN=.' .env && ! grep -qE '^ALERTMANAGER_NTFY_TOKEN=tk_[a-z0-9]{29}$' .env; then
    echo "ERROR: ALERTMANAGER_NTFY_TOKEN no tiene forma de token de ntfy (tk_ + 29)." >&2
    exit 1
fi

if (( DO_PULL )); then
    echo ">> git pull..."
    git pull --ff-only
fi

if (( DO_DEPLOY )); then
    # Antes de tocar nada: si compose tuviera que recrear una red (cambio de
    # subred), el up fallaria a medias y dejaria los contenedores sin red.
    echo ">> comprobando las redes..."
    ./deploy/check-networks.sh

    echo ">> docker compose build..."
    docker compose build

    echo ">> docker compose up -d..."
    docker compose up -d

    echo ">> esperando a que los servicios arranquen..."
    sleep 5
    docker compose ps

    echo
    echo ">> deploy terminado. Revisa los logs con:  docker compose logs -f <servicio>"
fi
