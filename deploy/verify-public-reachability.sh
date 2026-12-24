#!/usr/bin/env bash
# ============================================================================
# J5-3 公网连通性自检（嵇宇锋）
# ----------------------------------------------------------------------------
# 用途：隧道起来后，验证平台能否访问到我们的商城接口（操作手册 4.3）。
#
# 用法：
#   BASE='https://xxx.trycloudflare.com' \
#   KEY='g1-agent-ae48aabf37d76ce596ba06ad' \
#   bash deploy/verify-public-reachability.sh
#
# 预期：下面两项都返回 200 且 JSON 正常，才算公网通了。
# ============================================================================

set -uo pipefail

BASE="${BASE:?请设置 BASE，形如 https://xxx.trycloudflare.com}"
KEY="${KEY:?请设置 KEY，即四接口共用的 API Key}"

echo "==> 自检目标：${BASE}"

echo
echo "===== 1. 发现文档（公开可读） ====="
code=$(curl -s -o /tmp/acp.json -w '%{http_code}' "${BASE}/.well-known/acp.json")
echo "HTTP ${code}"
[ "${code}" = "200" ] && python -m json.tool </tmp/acp.json || echo "  发现文档不可达！"

echo
echo "===== 2. feed 接口（带鉴权 + 版本头） ====="
code=$(curl -s -o /tmp/feed.json -w '%{http_code}' \
  -H "Authorization: Bearer ${KEY}" \
  -H "API-Version: 2026-11-19" \
  "${BASE}/api/agent/feed?page=1&size=50")
echo "HTTP ${code}"
[ "${code}" = "200" ] && python -m json.tool </tmp/feed.json || echo "  feed 不可达（可能尚未实现）！"

echo
echo "===== 3. Cart 接口（创建空购物车） ====="
code=$(curl -s -o /tmp/cart.json -w '%{http_code}' \
  -X POST \
  -H "Authorization: Bearer ${KEY}" \
  -H "API-Version: 2026-11-19" \
  -H "Idempotency-Key: verify-$(date +%s)" \
  -H "Content-Type: application/json" \
  -d '{"line_items":[]}' \
  "${BASE}/carts")
echo "HTTP ${code}"
[ "${code}" = "201" ] && python -m json.tool </tmp/cart.json || echo "  Cart 不可达！"

echo
echo "==> 自检结束。全部 200/201 即公网可达，可到平台「商家接入」页登记并点「测试连接」。"
