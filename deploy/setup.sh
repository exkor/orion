#!/usr/bin/env bash
# Sets up an Ubuntu 22.04/24.04 VPS to run Orion headless. Run as root: sudo bash setup.sh
# Safe to run again; it keeps existing configs, logins and the token.
set -euo pipefail

MC_VERSION="26.2"
HMC_VERSION="3.0.0-RC9"
BOT_USER="orion"
BOT_HOME="/home/${BOT_USER}"
GAME_DIR="${BOT_HOME}/game"
HMC_JAR="/opt/orion/headlessmc.jar"
GAME_HEAP="2500M"

if [[ $EUID -ne 0 ]]; then
  echo "Run as root: sudo bash setup.sh" >&2
  exit 1
fi

step() { echo; echo "==> $*"; }

step "Packages"
apt-get update -q
apt-get install -y -q curl wget gpg jq ufw ca-certificates apt-transport-https

step "Java 25 (Eclipse Temurin)"
if ! dpkg -s temurin-25-jdk >/dev/null 2>&1; then
  wget -qO- https://packages.adoptium.net/artifactory/api/gpg/key/public | gpg --dearmor --yes -o /usr/share/keyrings/adoptium.gpg
  codename="$(. /etc/os-release && echo "${VERSION_CODENAME}")"
  echo "deb [signed-by=/usr/share/keyrings/adoptium.gpg] https://packages.adoptium.net/artifactory/deb ${codename} main" \
    > /etc/apt/sources.list.d/adoptium.list
  apt-get update -q
  apt-get install -y -q temurin-25-jdk
fi
JAVA_HOME_DIR="/usr/lib/jvm/temurin-25-jdk-$(dpkg --print-architecture)"
JAVA="${JAVA_HOME_DIR}/bin/java"
"${JAVA}" -version 2>&1 | head -1
HMC_PROPS="-Dhmc.files.game=${GAME_DIR} -Dhmc.java.versions=${JAVA_HOME_DIR} -Dhmc.updater.enabled=false -Dhmc.jline.enabled=false"

step "User ${BOT_USER}"
id -u "${BOT_USER}" >/dev/null 2>&1 || useradd --create-home --shell /bin/bash "${BOT_USER}"
as_bot() { (cd "${BOT_HOME}" && sudo -u "${BOT_USER}" -H "$@"); }

step "HeadlessMC ${HMC_VERSION}"
mkdir -p /opt/orion
curl -fsSL -o "${HMC_JAR}.tmp" "https://github.com/headlesshq/headlessmc/releases/download/${HMC_VERSION}/headlessmc.jar"
mv "${HMC_JAR}.tmp" "${HMC_JAR}"
chmod 644 "${HMC_JAR}"
as_bot mkdir -p "${BOT_HOME}/.config/headlessmc" "${GAME_DIR}/mods" "${GAME_DIR}/config/orion"
cat > "${BOT_HOME}/.config/headlessmc/config.properties" <<EOF
hmc.files.game=${GAME_DIR}
hmc.java.versions=${JAVA_HOME_DIR}
hmc.updater.enabled=false
hmc.jline.enabled=false
EOF
chown "${BOT_USER}:${BOT_USER}" "${BOT_HOME}/.config/headlessmc/config.properties"

step "Minecraft ${MC_VERSION} + Fabric (download only)"
as_bot "${JAVA}" ${HMC_PROPS} -jar "${HMC_JAR}" launch --dry-run fabric "${MC_VERSION}"

step "Fabric API for ${MC_VERSION}"
api_url="$(curl -fsSL "https://api.modrinth.com/v2/project/fabric-api/version?game_versions=%5B%22${MC_VERSION}%22%5D&loaders=%5B%22fabric%22%5D" \
  | jq -r '[.[] | select(.version_type == "release")][0].files[] | select(.primary) | .url')"
if [[ -z "${api_url}" || "${api_url}" == "null" ]]; then
  echo "No Fabric API release for ${MC_VERSION} on Modrinth" >&2
  exit 1
fi
rm -f "${GAME_DIR}"/mods/fabric-api-*.jar
as_bot curl -fsSL -o "${GAME_DIR}/mods/$(basename "${api_url}")" "${api_url}"
echo "$(basename "${api_url}")"

step "Game options and Orion config (only if missing)"
if [[ ! -f "${GAME_DIR}/options.txt" ]]; then
  as_bot tee "${GAME_DIR}/options.txt" >/dev/null <<'EOF'
onboardAccessibility:false
skipMultiplayerWarning:true
pauseOnLostFocus:false
narrator:0
renderDistance:2
simulationDistance:5
maxFps:10
soundCategory_master:0.0
EOF
fi
if [[ ! -f "${GAME_DIR}/config/orion/config.json" ]]; then
  echo '{ "autoConnect": true }' | as_bot tee "${GAME_DIR}/config/orion/config.json" >/dev/null
fi

step "systemd service"
cat > /etc/systemd/system/orion.service <<EOF
[Unit]
Description=Orion (headless Minecraft + Fabric)
Wants=network-online.target
After=network-online.target tailscaled.service
StartLimitIntervalSec=0

[Service]
User=${BOT_USER}
WorkingDirectory=${BOT_HOME}
ExecStart=${JAVA} -Xmx256M ${HMC_PROPS} -jar ${HMC_JAR} launch --headless --jvm "-Xmx${GAME_HEAP}" fabric ${MC_VERSION}
Restart=always
RestartSec=30
TimeoutStopSec=60

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable orion.service >/dev/null

step "Tailscale"
if ! command -v tailscale >/dev/null 2>&1; then
  curl -fsSL https://tailscale.com/install.sh | sh
fi
if ! tailscale status >/dev/null 2>&1; then
  echo "Open the link below to add this server to your Tailscale network:"
  tailscale up
fi
tailscale ip -4 || true

step "Firewall: SSH and Tailscale only"
ufw allow OpenSSH >/dev/null
ufw allow in on tailscale0 >/dev/null
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
ufw --force enable >/dev/null
ufw status | head -5

cat <<EOF

Done. Next:
  1. Log in to the Minecraft account (once; follow the link it prints):
       cd ${BOT_HOME} && sudo -u ${BOT_USER} -H ${JAVA} ${HMC_PROPS} -jar ${HMC_JAR} login
  2. From your PC, build and upload the mod:
       deploy/deploy.sh <this server's Tailscale name or IP>
  3. Watch it:
       journalctl -u orion -f
  4. Open http://$(tailscale ip -4 2>/dev/null | head -1 || echo '<tailscale-ip>'):8765/ on your phone or PC.
     Token: sudo cat ${GAME_DIR}/config/orion/token.txt
EOF
