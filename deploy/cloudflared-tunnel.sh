#!/usr/bin/env bash
# ============================================================================
# J5-3 公网部署：cloudflared 隧道启动脚本（嵇宇锋）
# ----------------------------------------------------------------------------
# 用途：把本地商城服务通过 cloudflared Quick Tunnel 暴露为公网 HTTPS 地址，
#       供课程平台「商家接入」页登记（feed / cart / checkout / agent_url）。
#
# 用法：
#   1. 先起商城服务（端口 8080）：
#        AGENT_API_KEY='...' DB_PASSWORD='...' mvn -f server/pom.xml spring-boot:run
#   2. 另开终端跑本脚本：
#        bash deploy/cloudflared-tunnel.sh
#   3. 记下输出的 https://xxx.trycloudflare.com 地址（记为 BASE），
#      到平台商家接入页登记，并把地址同步给全组（陈星宇 C5-1 重登记）。
#
# 注意（操作手册 4.1）：
#   - 隧道进程必须保持运行，断了平台就访问不到（已有三组因连不上掉线）。
#   - Quick Tunnel 地址每次启动都会变，变了要重新到平台更新登记。
#   - 若已有稳定公网服务器，直接把服务部署上去更可靠。
# ============================================================================

set -euo pipefail

LOCAL_URL="${LOCAL_URL:-http://localhost:8080}"

if ! command -v cloudflared >/dev/null 2>&1; then
  echo "错误：未检测到 cloudflared。请先安装：" >&2
  echo "  macOS:   brew install cloudflared" >&2
  echo "  Windows: winget install Cloudflare.cloudflared" >&2
  echo "  Linux:   见 https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/downloads/" >&2
  exit 1
fi

echo "==> 启动 cloudflared Quick Tunnel，映射 ${LOCAL_URL} ..."
echo "==> 公网地址将在下方出现（形如 https://xxx.trycloudflare.com），请记下它。"
echo "==> 按 Ctrl+C 停止隧道（平台将立即无法访问）。"

# Quick Tunnel：无需登录 Cloudflare 账号，每次启动随机分配一个子域名
exec cloudflared tunnel --url "${LOCAL_URL}"
