#!/usr/bin/env bash
# Builds the mod and installs it on the VPS, then restarts the bot. Run from the repo root in Git Bash:
#   deploy/deploy.sh <vps tailscale name or ip>     (or set ORION_HOST)
set -euo pipefail

HOST="${1:-${ORION_HOST:-}}"
if [[ -z "${HOST}" ]]; then
  echo "usage: deploy/deploy.sh <vps host>" >&2
  exit 1
fi

if [[ -d "/c/Program Files/Eclipse Adoptium/jdk-25.0.5.8-hotspot" ]]; then
  export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-25.0.5.8-hotspot"
fi
gradle="./gradlew"
[[ -f ./gradlew.bat && "$(uname -s)" == MINGW* ]] && gradle="./gradlew.bat"
"${gradle}" build --console=plain -q

ssh_opts=()
[[ -f "${HOME}/.ssh/orion_vps" ]] && ssh_opts=(-i "${HOME}/.ssh/orion_vps")

jar="$(ls -t build/libs/orion-*.jar | grep -v -- '-sources' | head -1)"
echo "Uploading ${jar} to ${HOST}"
scp -q "${ssh_opts[@]}" "${jar}" "root@${HOST}:/tmp/orion.jar"
ssh "${ssh_opts[@]}" "root@${HOST}" 'set -e
  rm -f /home/orion/game/mods/orion*.jar
  install -o orion -g orion -m 644 /tmp/orion.jar /home/orion/game/mods/orion.jar
  rm -f /tmp/orion.jar
  systemctl restart orion
  echo "Restarted. Logs: journalctl -u orion -f"'
