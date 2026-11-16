#!/usr/bin/env bash
# Arranca Steam Backlog: backend (Spring Boot) y frontend (Angular). Versión Linux/macOS de dev.ps1.
#
#   ./dev.sh          Modo desarrollo: backend en http://127.0.0.1:3000 y frontend con recarga automática en
#                     http://localhost:4200 (redirige /api al backend). Ctrl+C para los dos.
#   ./dev.sh --build  Compila el frontend y lo sirve el propio backend en http://127.0.0.1:3000.
#   --offline         Steam falso (resources/fake-steam), sin red ni clave. Se puede combinar con --build.
#                     Cuentas de prueba: meowtester, soulsenjoyer, coopsquad, pixelrogue, cozycorner, metroidmaker, privado, nuevo.

set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
backend="$root/backend"
frontend="$root/frontend"
port=3000
build=false
offline=false

for arg in "$@"; do
  case "$arg" in
    -b | --build) build=true ;;
    -o | --offline) offline=true ;;
    -h | --help) sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Opción desconocida: $arg (usa --build, --offline o --help)" >&2; exit 1 ;;
  esac
done

red=$'\e[31m' cyan=$'\e[36m' green=$'\e[32m' yellow=$'\e[33m' reset=$'\e[0m'
fail() { echo "${red}$*${reset}" >&2; exit 1; }
info() { echo "${cyan}$*${reset}"; }

# --- Comprobaciones previas ---
for cmd in java npm; do
  command -v "$cmd" >/dev/null || fail "No encuentro '$cmd' en el PATH."
done
if ! $offline && ! grep -qE '^STEAM_API_KEY=\S' "$root/.env" 2>/dev/null; then
  fail 'Falta STEAM_API_KEY. Copia .env.example a .env y rellénala, o usa --offline para el Steam falso.'
fi
if [[ ! -d "$frontend/node_modules" ]]; then
  info 'Instalando dependencias del frontend...'
  (cd "$frontend" && npm ci) || fail 'npm ci ha fallado.'
fi

port_open() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
port_open "$port" && fail "El puerto $port ya está en uso. ¿Hay otra copia del backend en marcha?"
# Sin modo offline los datos van a MySQL (en offline, a una base en memoria). Solo se comprueba la de por defecto.
if ! $offline && ! grep -qE '^DB_URL=' "$root/.env" 2>/dev/null && ! port_open 3306; then
  fail 'MySQL no responde en localhost:3306. Arráncalo (sudo systemctl start mysql) o usa --offline.'
fi

if $build; then
  info 'Compilando el frontend...'
  (cd "$frontend" && npm run build) || fail 'El build del frontend ha fallado.'
fi

# Cada proceso va en su propio grupo (setsid) para poder terminarlo con todos sus hijos
# (mvnw lanza java y npm lanza node por debajo).
pids=()
cleanup() {
  trap - EXIT INT TERM
  for pid in "${pids[@]}"; do kill -TERM -- "-$pid" 2>/dev/null || true; done
  wait 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 130' INT TERM

run_args=(-q spring-boot:run)
if $offline; then
  info 'Arrancando backend en modo offline (Steam falso)...'
  run_args+=(-Dspring-boot.run.profiles=offline)
else
  info 'Arrancando backend...'
fi
(cd "$backend" && exec setsid sh ./mvnw "${run_args[@]}") &
pids+=($!)

# Espera a que el backend escuche antes de abrir el frontend, para que las primeras llamadas a /api no fallen.
until port_open "$port"; do
  kill -0 "${pids[0]}" 2>/dev/null || fail 'El backend se ha parado al arrancar. Revisa los mensajes de arriba.'
  sleep 0.5
done

if $build; then
  echo "${green}"$'\n'"Listo: http://127.0.0.1:$port  (Ctrl+C para parar)"$'\n'"${reset}"
else
  info 'Arrancando frontend...'
  (cd "$frontend" && exec setsid npm start) &
  pids+=($!)
  echo "${green}"$'\n'"Frontend: http://localhost:4200   Backend: http://127.0.0.1:$port  (Ctrl+C para parar)"$'\n'"${reset}"
fi

# Si cualquiera de los dos se cae, se para todo.
wait -n "${pids[@]}" || true
echo "${yellow}Uno de los procesos se ha parado; cerrando el resto.${reset}"
