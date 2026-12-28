#!/usr/bin/env bash
# ============================================================================
# 常开云服务器一键部署（迭代 5 验收实际采用方案）
# 组成：MySQL 8.0 容器 + GitHub Release app.jar（systemd）+ Caddy host 网络反代
# 用法：把本目录与 online-shop-0.5-iter5.jar 放到服务器 /opt/shop-cloud/，
#       执行 bash deploy-selfsigned.sh
# 说明：GHCR 大镜像在内陆机房常拉取超时，因此应用直接跑发布包 jar；
#       平台登记走 80 端口 HTTP（内地未备案纯 IP 不受拦截，平台不接受自签证书），
#       443 保留自签 HTTPS 供本地或支持自签的客户端使用。
# ============================================================================

set -euo pipefail

cd "$(dirname "$0")"
COMPOSE_FILE=docker-compose.selfsigned.yml
PUBLIC_IP="${PUBLIC_IP:-101.43.118.109}"

if [ ! -f .env ]; then
  cat > .env <<EOF
PUBLIC_IP=${PUBLIC_IP}
APP_TAG=0.5-iter5
DB_PASSWORD=$(openssl rand -hex 16)
AGENT_API_KEY=g1-agent-ae48aabf37d76ce596ba06ad
AGENT_BASE_URL=
AGENT_IMAGE_BASE_URL=http://${PUBLIC_IP}/uploads
DEEPSEEK_API_KEY=
DEEPSEEK_MODEL=deepseek-flash
EOF
  chmod 600 .env
  echo "==> 已生成 .env（随机数据库密码，仅本机保存）"
fi

# shellcheck disable=SC1091
set -a
. ./.env
set +a

mkdir -p certs
if [ ! -f certs/server.crt ] || [ ! -f certs/server.key ]; then
  echo "==> 生成自签证书（SAN=IP:${PUBLIC_IP}）"
  openssl req -x509 -newkey rsa:2048 -nodes -days 365 \
    -keyout certs/server.key -out certs/server.crt \
    -subj "/CN=${PUBLIC_IP}" \
    -addext "subjectAltName=IP:${PUBLIC_IP}" 2>/dev/null
  chmod 600 certs/server.key
fi

if [ ! -f app.jar ]; then
  echo "错误：缺少 app.jar，请从 GitHub Release v0.5-iter5 下载后放到本目录。" >&2
  exit 1
fi

echo "==> 启动 MySQL 与 Caddy（镜像 docker.io/library/mysql:8.0、caddy:2-alpine）"
sudo docker compose -f "${COMPOSE_FILE}" up -d
echo "==> 等待 MySQL 就绪"
for i in $(seq 1 30); do
  if sudo docker exec shop-mysql mysqladmin ping -h 127.0.0.1 -uroot -p"${DB_PASSWORD}" --silent 2>/dev/null; then
    break
  fi
  sleep 2
done

echo "==> 安装并启动应用 systemd 服务"
sudo tee /etc/systemd/system/shop-app.service >/dev/null <<'EOF'
[Unit]
Description=Online Shop Iter5 App
After=network-online.target docker.service
Wants=network-online.target

[Service]
Type=simple
WorkingDirectory=/opt/shop-cloud
EnvironmentFile=/opt/shop-cloud/.env
Environment=DB_URL=jdbc:mysql://127.0.0.1:3306/onlineshop?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&rewriteBatchedStatements=true
Environment=DB_USER=root
Environment=SERVER_PORT=8080
Environment=SERVER_ADDRESS=127.0.0.1
ExecStart=/usr/bin/java -Xms256m -Xmx512m -Duser.timezone=Asia/Shanghai -jar /opt/shop-cloud/app.jar
Restart=always
RestartSec=5
User=ubuntu

[Install]
WantedBy=multi-user.target
EOF
sudo chown ubuntu:ubuntu .env
sudo systemctl daemon-reload
sudo systemctl enable --now shop-app

echo "==> 等待应用就绪（最多 120 秒）"
ready=0
for i in $(seq 1 60); do
  if curl -fsS -o /dev/null http://127.0.0.1:8080/api/products; then
    echo "    应用已就绪（第 ${i} 次探测）"
    ready=1
    break
  fi
  sleep 2
done
if [ "${ready}" != "1" ]; then
  echo "错误：应用未就绪，请查看 journalctl -u shop-app -n 50" >&2
  exit 1
fi

echo
echo "==> 公网 HTTP 自检（平台登记口径）："
echo "    curl http://${PUBLIC_IP}/.well-known/acp.json"
echo "    curl -H 'Authorization: Bearer ${AGENT_API_KEY}' -H 'API-Version: 2026-11-19' http://${PUBLIC_IP}/api/agent/feed"
echo
echo "==> 空库需先登录 admin/seller123 发布商品，再到课程平台商家接入页登记 http://${PUBLIC_IP} 并点测试连接。"
