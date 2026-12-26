#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

echo "=== Online Arena 24/7 Relay Server Setup ==="

# 1. Install Docker if missing
if ! command -v docker >/dev/null 2>&1; then
  echo "[1/3] Docker not found. Installing Docker Engine & Compose plugin..."
  sudo apt-get update -y
  sudo apt-get install -y ca-certificates curl gnupg
  curl -fsSL https://get.docker.com | sudo sh
  sudo systemctl enable --now docker
else
  echo "[1/3] Docker is already installed: $(docker --version)"
fi

# Verify docker compose plugin is available
if ! docker compose version >/dev/null 2>&1; then
  echo "Docker Compose plugin missing. Installing docker-compose-plugin..."
  sudo apt-get update -y
  sudo apt-get install -y docker-compose-plugin
fi

# 2. Configure UFW firewall ports
echo "[2/3] Opening PPSSPP Ad-Hoc & Postoffice relay ports (27312/tcp, 27313/tcp)..."
if command -v ufw >/dev/null 2>&1; then
  sudo ufw allow 27312/tcp comment "PPSSPP adhocctl_server"
  sudo ufw allow 27313/tcp comment "PPSSPP aemu_postoffice relay"
  sudo ufw allow 27312/udp comment "PPSSPP adhocctl_server ENet"
  sudo ufw allow 27313/udp comment "PPSSPP aemu_postoffice ENet"
  if sudo ufw status | grep -q "Status: inactive"; then
    echo "Note: UFW is installed but inactive. Rules were added; enable UFW manually if desired (ensure SSH port 22 is allowed first)."
  fi
else
  echo "Note: UFW is not installed. Ensure TCP ports 27312 and 27313 are open in your cloud firewall/security group."
fi

# 3. Pull and start the 24/7 relay stack
echo "[3/3] Starting Online Arena relay containers..."
sudo docker compose pull
sudo docker compose up -d

echo ""
echo "=== Online Arena Relay Stack is LIVE ==="
sudo docker compose ps
echo ""
echo "Clients can now connect using this server's public IP or domain."
echo "Ports: 27312/tcp (adhocctl_server) and 27313/tcp (aemu_postoffice)"
