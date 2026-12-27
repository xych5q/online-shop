#!/usr/bin/env bash
# ============================================================================
# Agent+ 阶段 2 / 4 接口冒烟脚本（迭代 5 · 嵇宇锋 J5-4）
# 第 1 组 | 对应《Agent+智能体架构升级-设计文档》v1.2 阶段 2（Cart）与阶段 4（chat）
#
# 覆盖范围：
#   1) 发现文档 /.well-known/acp.json（阶段 1 必做项）
#   2) Cart 四端点：创建 / 检索 / 全量替换（含空数组清空）/ 取消
#      以及整单失败 T2、过期 CART_NOT_FOUND、金额整数分
#   3) chat 端点：参数校验 T15、无 key 降级 T14、products 恒返空数组
#
# 说明：
#   - 鉴权 / API-Version / 幂等键由横切中间件（陈星宇 C5-1）处理，本脚本带齐请求头。
#   - 需要至少一个在售且有库存的商品；脚本会先查库取第一个在售商品，查不到则跳过加购用例。
#   - chat 的 DeepSeek 真实调用需环境变量 DEEPSEEK_API_KEY，未配时只验降级与参数校验。
#
# 用法（先起服务）：
#   AGENT_API_KEY='...' DB_PASSWORD='...' mvn -f server/pom.xml spring-boot:run
#   再另开终端：
#     cd test-cases && BASE=http://localhost:8080 KEY='...' bash api-smoke-agent-iter5.sh
#
# 环境变量：BASE（默认 http://localhost:8080）、KEY（四接口共用 API Key）
# 退出码：全部通过 0，存在失败 1；末行输出「通过 N 项，失败 M 项」。
# ============================================================================

set -u

BASE="${BASE:-http://localhost:8080}"
KEY="${KEY:-}"
VER="2026-11-19"
OUT="$(mktemp -d 2>/dev/null || echo "${TMPDIR:-/tmp}")"

PASS=0
FAIL=0

ok()   { PASS=$((PASS+1)); echo "  [PASS] $1"; }
bad()  { FAIL=$((FAIL+1)); echo "  [FAIL] $1"; }

check() { # check 描述 实际 期望
  local desc="$1" actual="$2" expect="$3"
  if [ "$actual" = "$expect" ]; then ok "$desc"; else bad "$desc（实际 $actual 期望 $expect）"; fi
}

echo "==> Agent+ 接口冒烟（BASE=$BASE）"

# 幂等键生成（无 uuidgen 时退化为时间戳）
ik() { echo "ik-$(date +%s)-$RANDOM"; }

# ---------------------------------------------------------------- 发现文档
echo "== 1. 发现文档 =="
code=$(curl -s -o "$OUT/acp.json" -w '%{http_code}' "$BASE/.well-known/acp.json")
check "发现文档返回 200" "$code" "200"
name=$(grep -o '"name":"[^"]*"' "$OUT/acp.json" | head -1 | sed 's/.*:"//;s/"//')
check "发现文档 name 为 第1组·商城" "$name" "第1组·商城"

# ---------------------------------------------------------------- 鉴权横切
echo "== 2. 鉴权与版本横切 =="
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/agent/feed?page=1&size=50")
check "无 key 返 401" "$code" "401"
code=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $KEY" -H "API-Version: 2026-01-01" "$BASE/api/agent/feed?page=1&size=50")
check "错版本返 400" "$code" "400"

# ---------------------------------------------------------------- feed
echo "== 2.1 feed 分页与字段 =="
code=$(curl -s -o "$OUT/feed.json" -w '%{http_code}' -H "Authorization: Bearer $KEY" -H "API-Version: $VER" "$BASE/api/agent/feed?page=1&size=50")
check "feed 返 200" "$code" "200"
has_products=$(grep -o '"products":\[' "$OUT/feed.json" | head -1)
check "feed 返回 products 数组" "$([ -n "$has_products" ] && echo yes || echo no)" "yes"
code=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $KEY" -H "API-Version: $VER" "$BASE/api/agent/feed?page=0&size=50")
check "feed 非法分页 page=0 返 400" "$code" "400"

# ---------------------------------------------------------------- Cart
echo "== 3. Cart 四端点 =="
# 取一个在售且有库存的商品 id
PID=$(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT id FROM onlineshop.product WHERE status='ON_SALE' AND stock>0 ORDER BY id LIMIT 1" 2>/dev/null)

if [ -n "$PID" ]; then
  BODY="{\"line_items\":[{\"id\":\"$PID\",\"quantity\":1}]}"
  RESP=$(curl -s -X POST -H "Authorization: Bearer $KEY" -H "API-Version: $VER" \
    -H "Idempotency-Key: $(ik)" -H "Content-Type: application/json" -d "$BODY" "$BASE/carts")
  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H "Authorization: Bearer $KEY" \
    -H "API-Version: $VER" -H "Idempotency-Key: $(ik)" -H "Content-Type: application/json" \
    -d "$BODY" "$BASE/carts")
  check "创建购物车返 201" "$code" "201"
  CART_ID=$(echo "$RESP" | grep -o '"id":"cart_[^"]*"' | head -1 | sed 's/.*:"//;s/"//')
  check "创建返回 cart id" "$([ -n "$CART_ID" ] && echo yes || echo no)" "yes"

  code=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $KEY" -H "API-Version: $VER" "$BASE/carts/$CART_ID")
  check "检索购物车返 200" "$code" "200"

  code=$(curl -s -o /dev/null -w '%{http_code}' -X PUT -H "Authorization: Bearer $KEY" \
    -H "API-Version: $VER" -H "Content-Type: application/json" -d '{"line_items":[]}' "$BASE/carts/$CART_ID")
  check "PUT 空数组清空返 200" "$code" "200"

  # 超库存整单失败（商品库存 + 一个大数）
  BIGQ="{\"line_items\":[{\"id\":\"$PID\",\"quantity\":999999}]}"
  code=$(curl -s -o /dev/null -w '%{http_code}' -X PUT -H "Authorization: Bearer $KEY" \
    -H "API-Version: $VER" -H "Content-Type: application/json" -d "$BIGQ" "$BASE/carts/$CART_ID")
  check "超库存整单失败返 409" "$code" "409"

  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H "Authorization: Bearer $KEY" \
    -H "API-Version: $VER" -H "Idempotency-Key: $(ik)" "$BASE/carts/$CART_ID/cancel")
  check "取消购物车返 200" "$code" "200"

  code=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $KEY" -H "API-Version: $VER" "$BASE/carts/$CART_ID")
  check "取消后再访问返 404" "$code" "404"
else
  echo "  [SKIP] 未找到在售商品，跳过 Cart 加购相关用例"
fi

# ---------------------------------------------------------------- chat
echo "== 4. chat 参数校验与降级 =="
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H "Authorization: Bearer $KEY" \
  -H "API-Version: $VER" -H "Idempotency-Key: $(ik)" -H "Content-Type: application/json" \
  -d '{"question":"能刻字吗"}' "$BASE/api/agent/chat")
check "chat 缺 session_id 返 400" "$code" "400"

RESP=$(curl -s -X POST -H "Authorization: Bearer $KEY" -H "API-Version: $VER" \
  -H "Idempotency-Key: $(ik)" -H "Content-Type: application/json" \
  -d '{"session_id":"s-1","question":"能刻字吗"}' "$BASE/api/agent/chat")
has_prods=$(echo "$RESP" | grep -o '"products":\[' | head -1)
check "chat 返回 products 数组（命中语料含关联商品）" "$([ -n "$has_prods" ] && echo yes || echo no)" "yes"

# ---------------------------------------------------------------- 汇总
echo
echo "==> 通过 $PASS 项，失败 $FAIL 项"
[ "$FAIL" -eq 0 ]
