#!/usr/bin/env bash
# ============================================================================
# ACP 结算会话五端点端到端自测脚本（迭代 5 · 王振涛 W5-4）
# 第 1 组 | 对应《L5-3-W5-2-库存直扣接口契约》与设计文档 §5（W5-1~W5-4）
#
# 覆盖范围：
#   1) W5-1 创建 / 更新 / 检索：T10 锁价、整数分、权威状态响应、line_items 校验
#   2) W5-2 complete：手机号身份锚、原子扣减、订单与 permalink_url、
#      会话级幂等（同 key 重放 / 换 key 409 ORDER_ALREADY_EXISTS 带原订单）
#   3) W5-3 cancel：进行中可取消、已终态 405 SESSION_NOT_CANCELABLE
#   4) 边界用例：空 line_items 400、商品不存在 404 PRODUCT_NOT_FOUND、
#      下架商品 400、库存不足 409 STOCK_NOT_ENOUGH 整单回滚且会话保持 in_progress、
#      会话不存在 404 SESSION_NOT_FOUND、缺 buyer.phone 400
#
# 说明：
#   - 鉴权 / API-Version / Idempotency-Key / 商户级幂等缓存由陈星宇 C5-1 横切中间件负责，
#     本脚本带齐请求头，不重复验横切（见 api-smoke-agent-iter5.sh）。
#   - 商品 feed id 为 "P-" + product.id（林初俊 L5-1/L5-2 编码）。
#   - 需要至少一个在售且有库存的商品，且本地 mysql 客户端可连库读取商品与库存。
#
# 用法（先起服务）：
#   cd test-cases && BASE=http://localhost:8080 KEY='...' bash api-smoke-checkout-sessions.sh
#
# 环境变量：BASE（默认 http://localhost:8080）、KEY（API Key）、DB_USER、DB_PASSWORD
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
  if [ "$2" = "$3" ]; then ok "$1"; else bad "$1（实际 $2 期望 $3）"; fi
}
ik() { echo "ik-$(date +%s)-$RANDOM"; }

# 统一请求：req <方法> <路径> <json体> <幂等键> [额外curl参数...]
# 输出 response body 到 $OUT/resp，HTTP 状态码到 $OUT/code，响应头到 $OUT/hdr
req() {
  local method="$1" path="$2" body="$3" key="$4"; shift 4
  local -a args=(-s --noproxy '*' -w '%{http_code}' -D "$OUT/hdr" -o "$OUT/resp" -X "$method" "$BASE$path")
  args+=(-H "Authorization: Bearer $KEY" -H "API-Version: $VER")
  [ -n "$key" ] && args+=(-H "Idempotency-Key: $key")
  if [ -n "$body" ]; then
    # Windows Git Bash 命令行传中文会按 GBK 交给原生 curl.exe；统一写 UTF-8 临时文件。
    printf '%s' "$body" > "$OUT/body.json"
    args+=(-H 'Content-Type: application/json' --data-binary "@$OUT/body.json")
  fi
  args+=("$@")
  printf '%s' "$(curl "${args[@]}")" > "$OUT/code"
}
jget() { # jget <json字段> [文件] —— 仅提取简单字符串/数字值
  grep -o "\"$1\":\(\"[^\"]*\"\|[0-9][0-9]*\)" "${2:-$OUT/resp}" | head -1 | sed 's/.*://;s/"//g'
}

echo "==> ACP 结算会话端到端自测（BASE=$BASE）"

# 取一个在售且有库存的商品及其库存、单价（元）
read -r PID STOCK PRICE < <(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT id, stock, price FROM onlineshop.product WHERE status='ON_SALE' AND stock>0 ORDER BY id LIMIT 1" \
  2>/dev/null)
FEED="P-$PID"
# 元 → 整数分（四舍五入，与 CheckoutSessionService.toFen 一致）
UNIT_EXPECT=$(awk -v p="${PRICE:-0}" 'BEGIN{printf "%d", int(p*100 + 0.5)}')
OFF_PID=$(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT id FROM onlineshop.product WHERE status='OFF_SHELF' ORDER BY id LIMIT 1" 2>/dev/null)

if [ -z "$PID" ]; then
  echo "  [SKIP] 未找到在售有库存商品，无法执行结算会话用例"
  echo
  echo "==> 通过 $PASS 项，失败 $FAIL 项"
  exit 1
fi

# ---------------------------------------------------------------- W5-1 创建 / 更新 / 检索
echo "== 1. 创建、更新、检索（T10 锁价） =="
req POST /checkout_sessions "{\"line_items\":[{\"id\":\"$FEED\",\"quantity\":1}]}" "$(ik)"
check "创建会话返 200" "$(cat "$OUT/code")" "200"
SID=$(jget id)
check "返回 cs_ 会话 id" "$(echo "$SID" | grep -c '^cs_')" "1"
check "初始状态 in_progress" "$(jget status)" "in_progress"
check "line_items[].id 回填 feed id" "$(grep -o '"line_items":\[{"id":"[^"]*"' "$OUT/resp" | head -1 | sed 's/.*"id":"//;s/"//')" "$FEED"
UNIT=$(grep -o '"unit_price":[0-9]*' "$OUT/resp" | head -1 | sed 's/.*://')
check "unit_price 为整数分（与库内价一致）" "${UNIT:-空}" "$UNIT_EXPECT"

req GET "/checkout_sessions/$SID" "" ""
check "检索会话返 200" "$(cat "$OUT/code")" "200"
check "检索状态 in_progress" "$(jget status)" "in_progress"

req POST "/checkout_sessions/$SID" "{\"line_items\":[{\"id\":\"$FEED\",\"quantity\":2}]}" "$(ik)"
check "更新会话返 200" "$(cat "$OUT/code")" "200"
SUBTOTAL=$(grep -o '"amount":[0-9]*' "$OUT/resp" | head -1 | sed 's/.*://')
check "更新后 subtotal 为 2 倍单价" "${SUBTOTAL:-空}" "$((UNIT * 2))"

# ---------------------------------------------------------------- 边界：参数与商品
echo "== 2. 参数与商品边界 =="
req POST /checkout_sessions '{"line_items":[]}' "$(ik)"
check "空 line_items 返 400" "$(cat "$OUT/code")" "400"
check "错误码 INVALID_PARAMS" "$(jget code)" "INVALID_PARAMS"

req POST /checkout_sessions '{"line_items":[{"id":"P-999999999","quantity":1}]}' "$(ik)"
check "商品不存在返 404" "$(cat "$OUT/code")" "404"
check "错误码 PRODUCT_NOT_FOUND" "$(jget code)" "PRODUCT_NOT_FOUND"

if [ -n "$OFF_PID" ]; then
  req POST /checkout_sessions "{\"line_items\":[{\"id\":\"P-$OFF_PID\",\"quantity\":1}]}" "$(ik)"
  check "下架商品返 400" "$(cat "$OUT/code")" "400"
  check "错误码 INVALID_PARAMS" "$(jget code)" "INVALID_PARAMS"
else
  echo "  [SKIP] 无下架商品，跳过下架边界用例"
fi

req GET "/checkout_sessions/cs_not_exists" "" ""
check "会话不存在返 404" "$(cat "$OUT/code")" "404"
check "错误码 SESSION_NOT_FOUND" "$(jget code)" "SESSION_NOT_FOUND"

# ---------------------------------------------------------------- W5-2 complete 失败边界
echo "== 3. complete 失败边界（整单回滚） =="
STOCK_SID=$(curl -s --noproxy '*' -H "Authorization: Bearer $KEY" -H "API-Version: $VER" \
  -H "Idempotency-Key: $(ik)" -H 'Content-Type: application/json' \
  -d "{\"line_items\":[{\"id\":\"$FEED\",\"quantity\":$((STOCK + 1))}]}" "$BASE/checkout_sessions")
STOCK_ID=$(printf '%s' "$STOCK_SID" | grep -o '"id":"cs_[^"]*"' | head -1 | sed 's/.*:"//;s/"//')
PHONE="139$(date +%s | tail -c 8)"
req POST "/checkout_sessions/$STOCK_ID/complete" "{\"buyer\":{\"phone\":\"$PHONE\"}}" "$(ik)"
check "超库存 complete 返 409" "$(cat "$OUT/code")" "409"
check "错误码 STOCK_NOT_ENOUGH" "$(jget code)" "STOCK_NOT_ENOUGH"
check "param 指向 quantity" "$(jget param)" '$.line_items[0].quantity'
NOW_STOCK=$(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT stock FROM onlineshop.product WHERE id=$PID" 2>/dev/null)
check "库存未变化（整单回滚）" "$NOW_STOCK" "$STOCK"
req GET "/checkout_sessions/$STOCK_ID" "" ""
check "失败后会话仍 in_progress" "$(jget status)" "in_progress"

req POST "/checkout_sessions/$SID/complete" '{}' "$(ik)"
check "缺 buyer.phone 返 400" "$(cat "$OUT/code")" "400"
check "param 指向 buyer.phone" "$(jget param)" '$.buyer.phone'

# ---------------------------------------------------------------- W5-2 complete 成功与幂等
echo "== 4. complete 成功与幂等 =="
COMPLETE_BODY="{\"buyer\":{\"phone\":\"$PHONE\"},\"shipping_address\":{\"recipient\":\"自测\",\"phone\":\"$PHONE\",\"address\":\"自测路 1 号\"}}"
CKEY="$(ik)"
req POST "/checkout_sessions/$SID/complete" "$COMPLETE_BODY" "$CKEY"
check "complete 返 200" "$(cat "$OUT/code")" "200"
check "状态 completed" "$(jget status)" "completed"
check "order 带 checkout_session_id" "$(grep -c "\"checkout_session_id\":\"$SID\"" "$OUT/resp")" "1"
check "order 带 permalink_url" "$(grep -c '"permalink_url":"[^"]*pay.html?orderId=' "$OUT/resp")" "1"
AFTER_STOCK=$(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT stock FROM onlineshop.product WHERE id=$PID" 2>/dev/null)
check "库存按数量扣减 2" "$AFTER_STOCK" "$((STOCK - 2))"

# 同 key 重放：C5-1 商户级幂等缓存返回 200 + Idempotent-Replayed
req POST "/checkout_sessions/$SID/complete" "$COMPLETE_BODY" "$CKEY"
check "同 key 重放返 200" "$(cat "$OUT/code")" "200"
check "同 key 重放带 Idempotent-Replayed 头" "$(grep -ci 'Idempotent-Replayed: true' "$OUT/hdr")" "1"

# 换 key 重复 complete：W5-2 会话级幂等返 409 ORDER_ALREADY_EXISTS 带原订单
req POST "/checkout_sessions/$SID/complete" "$COMPLETE_BODY" "$(ik)"
check "换 key 重复 complete 返 409" "$(cat "$OUT/code")" "409"
check "order 仍在响应中" "$(grep -c '"checkout_session_id":"'$SID'"' "$OUT/resp")" "1"
check "库存未二次扣减" "$(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT stock FROM onlineshop.product WHERE id=$PID" 2>/dev/null)" "$((STOCK - 2))"

# ---------------------------------------------------------------- W5-3 cancel
echo "== 5. cancel 与两层状态机 =="
req POST "/checkout_sessions/$SID/cancel" "" "$(ik)"
check "已 completed 会话 cancel 返 405" "$(cat "$OUT/code")" "405"
check "错误码 SESSION_NOT_CANCELABLE" "$(jget code)" "SESSION_NOT_CANCELABLE"

CSID=$(curl -s --noproxy '*' -H "Authorization: Bearer $KEY" -H "API-Version: $VER" \
  -H "Idempotency-Key: $(ik)" -H 'Content-Type: application/json' \
  -d "{\"line_items\":[{\"id\":\"$FEED\",\"quantity\":1}]}" "$BASE/checkout_sessions" \
  | grep -o '"id":"cs_[^"]*"' | head -1 | sed 's/.*:"//;s/"//')
req POST "/checkout_sessions/$CSID/cancel" "" "$(ik)"
check "进行中会话 cancel 返 200" "$(cat "$OUT/code")" "200"
check "状态 canceled" "$(jget status)" "canceled"
check "cancel 不碰库存" "$(mysql -h 127.0.0.1 -u "${DB_USER:-root}" -p"${DB_PASSWORD:-}" -N \
  -e "SELECT stock FROM onlineshop.product WHERE id=$PID" 2>/dev/null)" "$((STOCK - 2))"

echo
echo "==> 通过 $PASS 项，失败 $FAIL 项"
[ "$FAIL" -eq 0 ]
