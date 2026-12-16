#!/usr/bin/env bash
# ============================================================================
# 在线购物系统 · 接口冒烟测试脚本（迭代 4）
# 第 1 组 | 主笔：董嘉润（D4-5） | 对应《测试用例清单-迭代4》《售后域断言清单-迭代4》
#
# 覆盖范围（迭代 4 API 可观测链路）：
#   1) D4-3 收货地址簿：默认地址、上限、删除/归属校验
#   2) W4-4/W4-8/US-28 支付与订单：三渠道模拟支付、失败重试、渠道切换、
#      支付成功固定、下单扣库存、取消窗口、物流/确认收货
#   3) L4 配送：发货事件自动建 Shipment、四态单向推进、运单号只改一次、
#      买家/卖家物流视图、权限
#   4) D4-2/D4-5 售后：COMPLETED 订单项申请、参数/权限/期限校验、
#      撤回与驳回后重提一次、商家受理登记、退款/退货/换货结果、
#      退货回补库存但不自动重新上架、售后不改订单状态
#
# 说明：个性化定价已接入 POST /api/orders（PR #65），本脚本的金额断言按
# 商品金额 − 优惠 + 运费校验首个订单的实付金额；各档位定价规则由
# PricingServiceTest / TC-C-16~27 覆盖。
# 24h 订单超时回补、订单全额退款流水/渠道等 HTTP 响应不可观测的规则由现有 JUnit
# 领域测试覆盖；售后按订单项实付退款金额暂无 HTTP 字段，见《售后域断言清单-迭代4》说明。
# 对不可观测项本脚本不伪造断言。
#
# 用法：
#   先起服务（建议干净库），再在仓库根目录执行：
#     cd test-cases && BASE=http://localhost:8090 bash api-smoke-iter4.sh
#
# 环境变量：BASE、SELLER_USER（默认 admin）、SELLER_PASS（默认 seller123）
# 退出码：全部通过 0，存在失败 1；末行输出「通过 N 项，失败 M 项」供 verify-all 解析。
# ============================================================================

BASE="${BASE:-http://localhost:8090}"
SELLER_USER="${SELLER_USER:-admin}"
SELLER_PASS="${SELLER_PASS:-seller123}"
IMG='data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII='
TS=$(date +%s)
TAIL="${TS: -6}"
BU1="smk4${TAIL}a"
BU2="smk4${TAIL}b"
BU3="smk4${TAIL}c"
BP1="135${TS: -8}"
BP2="136${TS: -8}"
BP3="137${TS: -8}"

CODE=""
BODY=""
PASS=0
FAIL=0
FAILED_IDS=""

# ---------- 工具函数 ----------
call() { # call <方法> <路径> <token> <body>
  local method="$1" path="$2" token="$3" body="$4" resp bodyfile=""
  local -a args=(-s --noproxy '*' -w $'\n%{http_code}' -X "$method" "$BASE$path")
  [ -n "$token" ] && args+=(-H "X-Token: $token")
  if [ -n "$body" ]; then
    # Windows Git Bash 传中文命令行参数会按 ANSI(GBK) 交给原生 curl.exe；
    # 统一写 UTF-8 临时文件，避免 JSON 中文乱码。
    bodyfile=$(mktemp ./smoke4-body.XXXXXX)
    printf '%s' "$body" > "$bodyfile"
    args+=(-H 'Content-Type: application/json' -d "@$bodyfile")
  fi
  resp=$(curl "${args[@]}")
  rm -f "$bodyfile"
  CODE="${resp##*$'\n'}"
  BODY="${resp%$'\n'*}"
}

pass() { PASS=$((PASS + 1)); printf '  [\033[32mPASS\033[0m] %-14s %s\n' "$1" "$2"; }
fail() {
  FAIL=$((FAIL + 1)); FAILED_IDS="$FAILED_IDS $1"
  printf '  [\033[31mFAIL\033[0m] %-14s %s\n' "$1" "$2"
}

expect() { # expect <编号> <描述> <期望状态码> [响应必须包含的字符串]
  local id="$1" desc="$2" want="$3" wantstr="${4:-}"
  if [ "$CODE" = "$want" ] && { [ -z "$wantstr" ] || printf '%s' "$BODY" | grep -qF -- "$wantstr"; }; then
    pass "$id" "$desc"
  else
    local detail=""
    [ -n "$wantstr" ] && detail=" 且响应含 \"$wantstr\""
    fail "$id" "$desc"
    printf '           期望 %s%s，实际 HTTP %s，响应：%s\n' "$want" "$detail" "$CODE" "$BODY"
  fi
}

expect_num() { # expect_num <编号> <描述> <字段> <期望值>（取最后一个数字字段）
  local id="$1" desc="$2" key="$3" want="$4" got
  got=$(printf '%s' "$BODY" | sed -n "s/.*\"$key\":\([0-9.-]\{1,\}\).*/\1/p")
  if [ "$got" = "$want" ]; then
    pass "$id" "$desc"
  else
    fail "$id" "$desc"
    printf '           期望 %s=%s，实际 %s，响应：%s\n' "$key" "$want" "$got" "$BODY"
  fi
}

expect_absent() { # expect_absent <编号> <描述> <不应出现的字符串>
  local id="$1" desc="$2" needle="$3"
  if printf '%s' "$BODY" | grep -qF -- "$needle"; then
    fail "$id" "$desc"
    printf '           响应不应包含 \"%s\"，实际：%s\n' "$needle" "$BODY"
  else
    pass "$id" "$desc"
  fi
}

expect_occ() { # expect_occ <编号> <描述> <字面串> <期望次数>
  local id="$1" desc="$2" needle="$3" want="$4" got
  got=$(printf '%s' "$BODY" | grep -oF -- "$needle" | wc -l | tr -d ' ')
  if [ "$got" = "$want" ]; then
    pass "$id" "$desc"
  else
    fail "$id" "$desc"
    printf '           期望 \"%s\" 出现 %s 次，实际 %s 次，响应：%s\n' "$needle" "$want" "$got" "$BODY"
  fi
}

json_str() { printf '%s' "$BODY" | sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p"; }
json_num() { printf '%s' "$BODY" | sed -n "s/.*\"$1\":\([0-9.-]\{1,\}\).*/\1/p"; }

order_status() { # order_status <token> <orderId>（只读买家订单列表第 1 页）
  call GET "/api/orders/my?page=1" "$1" ""
  printf '%s' "$BODY" | grep -oE "\"orderId\":$2,\"orderNo\":\"[^\"]*\",\"buyerUsername\":\"[^\"]*\",\"status\":\"[A-Z_]+\"" \
    | head -1 | sed -E 's/.*"status":"([A-Z_]+)".*/\1/'
}

expect_order_status() { # expect_order_status <编号> <描述> <token> <orderId> <期望状态>
  local id="$1" desc="$2" token="$3" order="$4" want="$5" got
  got=$(order_status "$token" "$order")
  if [ "$got" = "$want" ]; then
    pass "$id" "$desc"
  else
    fail "$id" "$desc"
    printf '           期望订单 %s 状态 %s，实际 %s\n' "$order" "$want" "$got"
  fi
}

echo "=============================================================="
echo " 在线购物系统 · 接口冒烟测试（迭代 4）"
echo " 服务地址： $BASE     卖家账号： $SELLER_USER"
echo "=============================================================="

# ============================================================
# 〇、准备：卖家登录、买家注册、类别与商品
# ============================================================
echo "---- 〇、准备数据 ----"

call POST /api/seller/login "" "{\"username\":\"$SELLER_USER\",\"password\":\"$SELLER_PASS\"}"
expect SET4-01 "卖家登录成功" 200 '"token"'
TOKEN=$(json_str token)

call POST /api/buyers/register "" "{\"username\":\"$BU1\",\"password\":\"smoke1234\",\"phone\":\"$BP1\",\"phoneConfirm\":\"$BP1\"}"
expect SET4-02 "注册买家 1" 200 '"ok":true'
call POST /api/buyers/register "" "{\"username\":\"$BU2\",\"password\":\"smoke1234\",\"phone\":\"$BP2\",\"phoneConfirm\":\"$BP2\"}"
expect SET4-03 "注册买家 2" 200 '"ok":true'
call POST /api/buyers/register "" "{\"username\":\"$BU3\",\"password\":\"smoke1234\",\"phone\":\"$BP3\",\"phoneConfirm\":\"$BP3\"}"
expect SET4-04 "注册买家 3" 200 '"ok":true'

call POST /api/buyers/login "" "{\"username\":\"$BU1\",\"password\":\"smoke1234\"}"
expect SET4-05 "买家 1 登录成功" 200 '"token"'
BT1=$(json_str token)
call POST /api/buyers/login "" "{\"username\":\"$BU2\",\"password\":\"smoke1234\"}"
expect SET4-06 "买家 2 登录成功" 200 '"token"'
BT2=$(json_str token)
call POST /api/buyers/login "" "{\"username\":\"$BU3\",\"password\":\"smoke1234\"}"
expect SET4-07 "买家 3 登录成功" 200 '"token"'
BT3=$(json_str token)

call POST /api/seller/categories "$TOKEN" "{\"name\":\"冒烟4一级$TAIL\"}"
expect SET4-08 "新建一级类别成功" 200 '"ok":true'
CAT1=$(json_num id)
call POST /api/seller/categories "$TOKEN" "{\"name\":\"冒烟4二级$TAIL\",\"parentId\":$CAT1}"
expect SET4-09 "新建二级类别成功" 200 '"ok":true'
CAT2=$(json_num id)

PUB_ID=""
publish_checked() { # <编号> <商品名> <价格> <库存>
  local id="$1" name="$2" price="$3" stock="$4"
  call POST /api/seller/products "$TOKEN" "{\"name\":\"$name\",\"categoryId\":$CAT2,\"description\":\"冒烟迭代4\",\"price\":$price,\"stock\":$stock,\"images\":[\"$IMG\"]}"
  if [ "$CODE" = 200 ] && printf '%s' "$BODY" | grep -qF '"id":'; then
    pass "$id" "发布商品 $name 成功"
    PUB_ID=$(json_num id)
  else
    fail "$id" "发布商品 $name 失败：$BODY"
    PUB_ID=""
  fi
}

publish_checked SET4-10 "冒烟4支付$TAIL" 15.00 5
P_PAY=$PUB_ID
publish_checked SET4-11 "冒烟4发货取消$TAIL" 18.00 2
P_CANCEL=$PUB_ID
publish_checked SET4-12 "冒烟4退款$TAIL" 25.00 4
P_REFUND=$PUB_ID
publish_checked SET4-13 "冒烟4退货$TAIL" 10.00 1
P_RETURN=$PUB_ID
publish_checked SET4-14 "冒烟4驳回$TAIL" 12.00 2
P_REJECT=$PUB_ID
publish_checked SET4-15 "冒烟4换货$TAIL" 14.00 2
P_EXCHANGE=$PUB_ID

# ============================================================
# 一、D4-3 收货地址簿
# ============================================================
echo "---- 一、收货地址簿（AD4） ----"

call GET /api/addresses "" ""
expect AD4-01 "未登录查地址簿被拒" 401 '未登录或登录已失效'

call GET /api/addresses "$BT1" ""
expect AD4-02 "新买家地址簿为空且返回上限" 200 '"total":0'
expect AD4-03 "地址簿返回 max=10" 200 '"max":10'

call POST /api/addresses "$BT1" "{\"receiver\":\"张三\",\"phone\":\"$BP1\",\"province\":\"浙江省\",\"city\":\"杭州市\",\"detail\":\"学源街18号\",\"tag\":\"学校\"}"
expect AD4-04 "首个地址自动设为默认" 200 '"defaultAddress":true'
A1=$(json_num id)
call POST /api/addresses "$BT1" "{\"receiver\":\"李四\",\"phone\":\"$BP1\",\"province\":\"浙江省\",\"city\":\"杭州市\",\"detail\":\"文渊路1号\",\"tag\":\"家\"}"
expect AD4-05 "新增第二个地址成功" 200 '"ok":true'
A2=$(json_num id)

call DELETE "/api/addresses/$A2" "$BT2" ""
expect AD4-06 "他人不能删除自己的地址（404）" 404 '地址不存在'

call PUT "/api/addresses/$A1" "$BT1" "{\"receiver\":\"张三改\",\"phone\":\"$BP1\",\"province\":\"浙江省\",\"city\":\"杭州市\",\"detail\":\"学源街18号\",\"tag\":\"学校\",\"defaultAddress\":false}"
expect AD4-07 "不能直接取消当前默认地址" 400 '至少保留一个默认地址'

call POST "/api/addresses/$A2/default" "$BT1" ""
expect AD4-08 "切换默认地址成功" 200 '"defaultAddress":true'

call DELETE "/api/addresses/$A1" "$BT1" ""
expect AD4-09 "删除非默认地址成功" 200 '"total":1'

call DELETE "/api/addresses/$A2" "$BT1" ""
expect AD4-10 "最后一个地址不可删除" 400 '至少保留一个收货地址'

for i in $(seq 2 10); do
  call POST /api/addresses "$BT1" "{\"receiver\":\"补足$i\",\"phone\":\"$BP1\",\"province\":\"浙江省\",\"city\":\"杭州市\",\"detail\":\"测试门牌$i\",\"tag\":\"测试\"}"
done
call GET /api/addresses "$BT1" ""
expect_num AD4-11 "地址簿达到 10 条上限" total 10

call POST /api/addresses "$BT1" "{\"receiver\":\"第十一个\",\"phone\":\"$BP1\",\"province\":\"浙江省\",\"city\":\"杭州市\",\"detail\":\"超限门口\",\"tag\":\"测试\"}"
expect AD4-12 "第 11 个地址被拒绝" 400 '最多保存 10 个收货地址'

# ============================================================
# 二、US-28 支付、订单流转与取消
# ============================================================
echo "---- 二、支付与订单（PAY4） ----"

call POST /api/orders "" "{\"items\":[{\"productId\":$P_PAY,\"quantity\":1}]}"
expect PAY4-01 "未登录下单被拒" 401 '未登录或登录已失效'

call POST /api/orders "$TOKEN" "{\"items\":[{\"productId\":$P_PAY,\"quantity\":1}]}"
expect PAY4-02 "卖家 token 不能下单" 401 '未登录或登录已失效'

call POST /api/orders "$BT1" "{\"items\":[{\"productId\":$P_PAY,\"quantity\":1}],\"addressId\":$A2}"
expect PAY4-03 "买家用默认地址下单成功，初始待支付" 200 '"status":"PENDING_PAYMENT"'
O1=$(json_num orderId)
expect_num PAY4-04 "首单立减+运费后应付 13.00（商品 15 − 首单 10 + 运费 8）" totalAmount 13.00

call GET "/api/products/$P_PAY" ""
expect_num PAY4-05 "下单即扣减库存（5→4）" stock 4

call POST "/api/orders/$O1/pay" "$BT2" '{"channel":"ALIPAY"}'
expect PAY4-06 "他人不能代付" 403 '无权操作该订单'
call POST "/api/orders/$O1/cancel" "$BT2" ""
expect PAY4-07 "他人不能取消订单" 403 '无权操作该订单'
call POST "/api/orders/$O1/pay" "$TOKEN" '{"channel":"ALIPAY"}'
expect PAY4-08 "卖家 token 不能代客支付" 401 '未登录或登录已失效'

call POST "/api/orders/$O1/pay" "$BT1" '{"channel":"CLIFF"}'
expect PAY4-09 "非法支付渠道被拒" 400 '不支持的支付渠道'

call POST "/api/orders/$O1/pay" "$BT1" '{"channel":"ALIPAY","simulateFailure":true}'
expect PAY4-10 "模拟支付失败返回失败结果" 200 '"ok":false'
expect PAY4-11 "模拟失败保持待支付" 200 '"status":"PENDING_PAYMENT"'
expect PAY4-12 "模拟失败返回 PAYMENT_FAILED" 200 '"error":"PAYMENT_FAILED"'

call POST "/api/orders/$O1/pay" "$BT1" '{"channel":"BANK_CARD"}'
expect PAY4-13 "失败后改银行卡渠道重试支付成功" 200 '"status":"PAID"'
expect PAY4-14 "支付流水携带所选渠道" 200 '"serialNo":"MOCK-BANK_CARD-'
expect PAY4-15 "支付金额等于订单应付 13.00" 200 '"amount":13.00'

call POST "/api/orders/$O1/pay" "$BT1" '{"channel":"ALIPAY"}'
expect PAY4-16 "支付成功后渠道固定，不能再次支付" 400 '仅待支付订单可支付'

call GET /api/orders/my "$BT1" ""
expect PAY4-17 "我的订单含新订单" 200 "\"orderId\":$O1"
expect PAY4-18 "我的订单返回 memberLevel" 200 '"memberLevel":"REGULAR"'
expect PAY4-19 "订单明细返回 orderItemId" 200 '"orderItemId":'
expect PAY4-20 "订单行含 completedAt 字段" 200 '"completedAt"'

expect_order_status PAY4-21 "支付成功后订单状态为 PAID" "$BT1" "$O1" PAID

call POST "/api/orders/$O1/cancel" "$BT1" ""
expect PAY4-22 "已支付订单取消成功" 200 '"status":"CANCELLED"'
expect_order_status PAY4-23 "取消后订单为 CANCELLED" "$BT1" "$O1" CANCELLED
call GET "/api/products/$P_PAY" ""
expect_num PAY4-24 "取消后库存回补到 5" stock 5
call POST "/api/orders/$O1/cancel" "$BT1" ""
expect PAY4-25 "重复取消被拒" 400 '订单已取消'

# ---- 订单 O2：支付宝支付、发货与确认收货 ----
call POST /api/orders "$BT1" "{\"items\":[{\"productId\":$P_PAY,\"quantity\":1}]}"
expect PAY4-26 "第二个订单下单成功" 200 '"status":"PENDING_PAYMENT"'
O2=$(json_num orderId)
call POST "/api/orders/$O2/pay" "$BT1" '{"channel":"ALIPAY"}'
expect PAY4-27 "支付宝渠道支付成功" 200 '"status":"PAID"'
expect PAY4-28 "支付宝支付流水前缀正确" 200 '"serialNo":"MOCK-ALIPAY-'
call GET "/api/seller/orders?page=1" "$TOKEN" ""
expect PAY4-29 "商家订单列表含该订单" 200 "\"orderId\":$O2"

call POST "/api/seller/orders/$O2/advance" "$TOKEN" ""
expect PAY4-30 "商家推进 PAID→CONFIRMED" 200 '"status":"CONFIRMED"'
call POST "/api/seller/orders/$O2/advance" "$TOKEN" ""
expect PAY4-31 "商家推进 CONFIRMED→PREPARED" 200 '"status":"PREPARED"'
call POST "/api/seller/orders/$O2/advance" "$TOKEN" ""
expect PAY4-32 "PREPARED 不能继续用 advance 代替发货" 400 '备货完成请调用发货接口录入快递与运单号'

# ---- 未发货物流视图 ----
call GET "/api/orders/$O2/shipment" "" ""
expect SHP4-01 "未登录查询物流被拒" 401 '未登录或登录已失效'
call GET "/api/orders/$O2/shipment" "$BT2" ""
expect SHP4-02 "买家不能查看他人订单物流" 403 '无权查看该订单'
call GET "/api/orders/$O2/shipment" "$BT1" ""
expect SHP4-03 "未发货时买家物流视图为待发货" 200 '"shipped":false'
expect SHP4-04 "未发货物流状态为待发货" 200 '"statusLabel":"待发货"'
call GET "/api/seller/orders/$O2/shipment" "$TOKEN" ""
expect SHP4-05 "未发货时卖家物流视图为待发货" 200 '"shipped":false'

call POST "/api/seller/orders/$O2/ship" "$TOKEN" '{"carrier":"EMS","trackingNo":"X"}'
expect SHP4-06 "非法快递公司发货被拒" 400 '不支持的快递公司'
call POST "/api/seller/orders/$O2/ship" "$TOKEN" '{"carrier":"ZHONGTO","trackingNo":""}'
expect SHP4-07 "空运单号发货被拒" 400 '运单号不能为空'

call POST "/api/seller/orders/$O2/ship" "$TOKEN" "{\"carrier\":\"ZHONGTO\",\"trackingNo\":\"ZTO4$TAIL\"}"
expect SHP4-08 "中通发货成功，订单转 SHIPPING" 200 '"status":"SHIPPING"'
expect SHP4-09 "发货响应携带 OrderShippedEvent" 200 '"event":"OrderShippedEvent"'
call GET "/api/products/$P_PAY" ""
expect_num SHP4-10 "发货不改变库存（仍 4）" stock 4

call GET "/api/orders/$O2/shipment" "$BT1" ""
expect SHP4-11 "买家可见发货后物流" 200 '"shipped":true'
expect SHP4-12 "发货后初始物流状态为已揽收" 200 '"status":"PICKED"'
expect SHP4-13 "物流视图携带中通与运单号" 200 "\"trackingNo\":\"ZTO4$TAIL\""
expect SHP4-14 "物流视图携带快递公司 ZHONGTO" 200 '"carrier":"ZHONGTO"'
expect SHP4-15 "初始物流轨迹操作人为 SELLER" 200 '"operator":"SELLER"'
expect SHP4-16 "初始运单号可修改" 200 '"canModifyTrackingNo":true'
expect_occ SHP4-17 "初始物流有 1 条轨迹" '"changedAt":' 1

call PUT "/api/seller/orders/$O2/shipment/tracking-no" "$TOKEN" "{\"trackingNo\":\"ZTO4$TAIL-1\"}"
expect SHP4-18 "第一次修改运单号成功且标记已改" 200 '"canModifyTrackingNo":false'
call PUT "/api/seller/orders/$O2/shipment/tracking-no" "$TOKEN" "{\"trackingNo\":\"ZTO4$TAIL-2\"}"
expect SHP4-19 "第二次修改运单号被拒" 400 '运单号只能修改一次'
call PUT "/api/seller/orders/$O2/shipment/tracking-no" "$TOKEN" '{"trackingNo":""}'
expect SHP4-20 "空运单号修改被拒" 400 '运单号不能为空'

call POST "/api/seller/orders/$O2/shipment/status" "$TOKEN" '{"status":"DELIVERED"}'
expect SHP4-21 "物流不能跳级到已签收" 400 '物流状态只能单向推进一级'
call POST "/api/seller/orders/$O2/shipment/status" "$TOKEN" '{"status":"IN_TRANSIT"}'
expect SHP4-22 "物流推进到运输中" 200 '"status":"IN_TRANSIT"'
call POST "/api/seller/orders/$O2/shipment/status" "$TOKEN" '{"status":"PICKED"}'
expect SHP4-23 "物流不能回退到已揽收" 400 '物流状态只能单向推进一级'

call POST "/api/orders/$O2/confirm-receipt" "$TOKEN" ""
expect PAY4-33 "卖家不能替客户确认收货" 401 '未登录或登录已失效'
call POST "/api/orders/$O2/confirm-receipt" "$BT2" ""
expect PAY4-34 "他人不能确认收货" 403 '无权操作该订单'
call POST "/api/orders/$O2/confirm-receipt" "$BT1" ""
expect PAY4-35 "买方可确认收货（物流尚未签收）" 200 '"status":"COMPLETED"'
call POST "/api/orders/$O2/confirm-receipt" "$BT1" ""
expect PAY4-36 "确认收货后重复确认被拒" 400 '仅开始发货订单可确认收货'
expect_order_status SHP4-24 "确认收货后交易完成" "$BT1" "$O2" COMPLETED

call POST "/api/seller/orders/$O2/advance" "$TOKEN" ""
expect PAY4-37 "交易完成后商家不能推进" 400 '当前状态不可由商家推进：COMPLETED'
call POST "/api/orders/$O2/cancel" "$BT1" ""
expect PAY4-38 "交易完成后买家不能取消" 400 '交易已完成，不可取消'
call POST "/api/seller/orders/$O2/cancel" "$TOKEN" ""
expect PAY4-39 "交易完成后商家不能取消" 400 '交易已完成，不可取消'

call POST "/api/seller/orders/$O2/shipment/status" "$TOKEN" '{"status":"OUT_FOR_DELIVERY"}'
expect SHP4-25 "物流推进到派送中" 200 '"status":"OUT_FOR_DELIVERY"'
call POST "/api/seller/orders/$O2/shipment/status" "$TOKEN" '{"status":"DELIVERED"}'
expect SHP4-26 "物流推进到已签收" 200 '"status":"DELIVERED"'
call POST "/api/seller/orders/$O2/shipment/status" "$TOKEN" '{"status":"DELIVERED"}'
expect SHP4-27 "已签收物流不能再推进" 400 '物流状态只能单向推进一级：已签收 → 已签收'
call GET "/api/orders/$O2/shipment" "$BT1" ""
expect SHP4-28 "签收后买家仍可查看物流" 200 '"statusLabel":"已签收"'
expect_occ SHP4-29 "签收后轨迹共 4 条" '"changedAt":' 4

# ---- 订单 O3：微信支付、SHIPPING 后取消窗口 ----
call POST /api/orders "$BT1" "{\"items\":[{\"productId\":$P_CANCEL,\"quantity\":1}]}"
expect PAY4-40 "第三个订单下单成功" 200 '"status":"PENDING_PAYMENT"'
O3=$(json_num orderId)
call POST "/api/orders/$O3/pay" "$BT1" '{"channel":"WECHAT"}'
expect PAY4-41 "微信渠道支付成功" 200 '"status":"PAID"'
expect PAY4-42 "微信支付流水前缀正确" 200 '"serialNo":"MOCK-WECHAT-'
call POST "/api/seller/orders/$O3/advance" "$TOKEN" ""
expect PAY4-43 "订单推进到 CONFIRMED" 200 '"status":"CONFIRMED"'
call POST "/api/seller/orders/$O3/advance" "$TOKEN" ""
expect PAY4-44 "订单推进到 PREPARED" 200 '"status":"PREPARED"'
call POST "/api/seller/orders/$O3/ship" "$TOKEN" "{\"carrier\":\"YUANTO\",\"trackingNo\":\"YT4$TAIL\"}"
expect PAY4-45 "圆通发货成功" 200 '"status":"SHIPPING"'

call POST "/api/orders/$O3/cancel" "$BT1" ""
expect PAY4-46 "已开始发货后买家不能取消" 400 '开始发货后买家不可取消'
call POST "/api/seller/orders/$O3/cancel" "$TOKEN" ""
expect PAY4-47 "开始发货后商家仍可取消" 200 '"status":"CANCELLED"'
expect_order_status PAY4-48 "商家取消后订单为 CANCELLED" "$BT1" "$O3" CANCELLED
call GET "/api/products/$P_CANCEL" ""
expect_num PAY4-49 "商家取消后库存回补到 2" stock 2

# ============================================================
# 三、售后域（D4-2 / D4-5）
# ============================================================
echo "---- 三、售后域（AS4） ----"

call GET /api/aftersales/my "" ""
expect AS4-01 "未登录查我的售后被拒" 401 '未登录或登录已失效'
call GET /api/seller/aftersales?page=1 "$BT3" ""
expect AS4-02 "买家 token 查卖家售后列表被拒" 401 '未登录或登录已失效'

# 先准备一笔待支付订单，用于校验「仅 COMPLETED 可申请」
call POST /api/orders "$BT3" "{\"items\":[{\"productId\":$P_REJECT,\"quantity\":1}]}"
PEND_OID=$(json_num orderId)
expect AS4-03 "构造待支付前置订单" 200 '"status":"PENDING_PAYMENT"'
call GET "/api/orders/my?page=1" "$BT3" ""
PEND_ITEM=$(printf '%s' "$BODY" | grep -oE '"orderItemId":[0-9]+' | head -1 | cut -d: -f2)
if [ -n "$PEND_ITEM" ]; then pass AS4-04 "取到待支付订单项 ID"; else fail AS4-04 "待支付订单项 ID 缺失"; fi

ORD_ID=""
ORD_ITEM_ID=""
complete_order() { # <后缀> <商品ID>；设置 ORD_ID / ORD_ITEM_ID，并断言构造成功
  local suffix="$1" pid="$2"
  ORD_ID=""; ORD_ITEM_ID=""
  call POST /api/orders "$BT3" "{\"items\":[{\"productId\":$pid,\"quantity\":1}]}"
  local oid; oid=$(json_num orderId)
  if [ "$CODE" != 200 ] || [ -z "$oid" ]; then fail "AS4-SETUP-$suffix" "售后前置下单失败：$BODY"; return; fi
  call POST "/api/orders/$oid/pay" "$BT3" '{"channel":"ALIPAY"}'
  if [ "$CODE" != 200 ]; then fail "AS4-SETUP-$suffix" "售后前置支付失败：$BODY"; return; fi
  call POST "/api/seller/orders/$oid/advance" "$TOKEN" ""
  if [ "$CODE" != 200 ]; then fail "AS4-SETUP-$suffix" "售后前置推进失败：$BODY"; return; fi
  call POST "/api/seller/orders/$oid/advance" "$TOKEN" ""
  if [ "$CODE" != 200 ]; then fail "AS4-SETUP-$suffix" "售后前置备货失败：$BODY"; return; fi
  call POST "/api/seller/orders/$oid/ship" "$TOKEN" "{\"carrier\":\"SF\",\"trackingNo\":\"SF4$TAIL$suffix\"}"
  if [ "$CODE" != 200 ]; then fail "AS4-SETUP-$suffix" "售后前置发货失败：$BODY"; return; fi
  call POST "/api/orders/$oid/confirm-receipt" "$BT3" ""
  if [ "$CODE" != 200 ]; then fail "AS4-SETUP-$suffix" "售后前置确认收货失败：$BODY"; return; fi
  call GET "/api/orders/my?page=1" "$BT3" ""
  local iid; iid=$(printf '%s' "$BODY" | grep -oE '"orderItemId":[0-9]+' | head -1 | cut -d: -f2)
  if [ -z "$iid" ]; then fail "AS4-SETUP-$suffix" "售后前置订单项 ID 缺失"; return; fi
  ORD_ID="$oid"; ORD_ITEM_ID="$iid"
  pass "AS4-SETUP-$suffix" "构造 COMPLETED 售后前置订单"
}

complete_order A "$P_REFUND"
OA=$ORD_ID; ITEM_A=$ORD_ITEM_ID
complete_order B "$P_RETURN"
OB=$ORD_ID; ITEM_B=$ORD_ITEM_ID
complete_order C "$P_REJECT"
OC=$ORD_ID; ITEM_C=$ORD_ITEM_ID
complete_order D "$P_EXCHANGE"
OD=$ORD_ID; ITEM_D=$ORD_ITEM_ID

call POST /api/aftersales "$BT3" "{\"orderId\":$PEND_OID,\"orderItemId\":$PEND_ITEM,\"title\":\"未完成订单申请\",\"description\":\"用于验证仅已完成订单可申请。\",\"imageUrls\":[]}"
expect AS4-05 "未完成订单申请售后被拒" 400 '只有交易完成的订单可以申请售后'

call POST /api/aftersales "$BT2" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"越权申请\",\"description\":\"非本人订单不能申请售后。\",\"imageUrls\":[]}"
expect AS4-06 "他人不能对本人订单申请售后" 403 '无权申请该订单的售后'

call POST /api/aftersales "$BT3" "{\"title\":\"缺少订单\",\"description\":\"缺订单标识。\",\"imageUrls\":[]}"
expect AS4-07 "缺少订单与订单项被拒" 400 '订单和订单项不能为空'

call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$PEND_ITEM,\"title\":\"错配订单项\",\"description\":\"订单项不属于该订单。\",\"imageUrls\":[]}"
expect AS4-08 "订单项不属于该订单被拒" 400 '订单项不属于该订单'

LONG_TITLE=$(printf 'a%.0s' {1..31})
LONG_DESC=$(printf 'b%.0s' {1..201})
call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"$LONG_TITLE\",\"description\":\"正常描述\",\"imageUrls\":[]}"
expect AS4-09 "标题超过 30 字被拒" 400 '售后标题不能超过 30 个字'
call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"描述超长\",\"description\":\"$LONG_DESC\",\"imageUrls\":[]}"
expect AS4-10 "描述超过 200 字被拒" 400 '问题描述不能超过 200 个字'
call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"图片过多\",\"description\":\"正常描述\",\"imageUrls\":[\"a.jpg\",\"b.png\",\"c.jpg\",\"d.png\"]}"
expect AS4-11 "图片超过 3 张被拒" 400 '最多上传 3 张图片'
call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"图片格式\",\"description\":\"正常描述\",\"imageUrls\":[\"bad.gif\"]}"
expect AS4-12 "非 JPG/PNG 图片被拒" 400 '仅支持 JPG/PNG 图片'

call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"商品破损\",\"description\":\"外包装破损，申请售后。\",\"imageUrls\":[\"a.jpg\",\"b.png\"]}"
expect AS4-13 "已完成订单项申请售后成功" 200 '"status":"PENDING"'
expect AS4-14 "新申请默认未受理" 200 '"accepted":false'
expect AS4-15 "售后单号以 AS 开头" 200 '"afterSaleNo":"AS'
expect AS4-16 "售后返回图片数组" 200 '"imageUrls":["a.jpg","b.png"]'
AS1=$(json_num afterSaleId)

call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"重复申请\",\"description\":\"重复提交应被拦截。\",\"imageUrls\":[]}"
expect AS4-17 "同一订单项处理中重复申请被拒" 400 '该订单项已有处理中的售后申请'

call GET /api/aftersales/my?page=1 "$BT3" ""
expect AS4-18 "买家售后列表含新申请" 200 "\"afterSaleId\":$AS1"
expect AS4-19 "买家售后列表返回 memberLevel" 200 '"memberLevel":"REGULAR"'
expect AS4-20 "买家售后列表返回订单项与商品名" 200 '"orderItemId":'

call POST "/api/aftersales/$AS1/withdraw" "$BT2" ""
expect AS4-21 "他人不能撤回售后申请" 403 '无权操作该售后申请'
call POST "/api/aftersales/$AS1/withdraw" "$BT3" ""
expect AS4-22 "买家撤回待处理售后成功" 200 '"ok":true'
call GET /api/aftersales/my?page=1 "$BT3" ""
expect_absent AS4-23 "撤回后申请记录不再返回" "\"afterSaleId\":$AS1"

call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"撤回后重提\",\"description\":\"撤回后可以重新申请。\",\"imageUrls\":[\"a.jpg\"]}"
expect AS4-24 "撤回后重新申请成功" 200 '"status":"PENDING"'
AS2=$(json_num afterSaleId)

call GET "/api/seller/aftersales?page=1&status=PENDING" "$TOKEN" ""
expect AS4-25 "卖家售后列表按 PENDING 筛选命中" 200 "\"afterSaleId\":$AS2"
call GET "/api/seller/aftersales?page=1&status=BAD" "$TOKEN" ""
expect AS4-26 "非法售后状态筛选值被拒" 400 '非法售后状态筛选值'
call GET "/api/seller/aftersales?page=1" "$TOKEN" ""
expect AS4-27 "卖家售后列表可读" 200 '"items":'

call POST "/api/seller/aftersales/$AS2/accept" "$TOKEN" ""
expect AS4-28 "商家受理登记成功" 200 '"accepted":true'
expect AS4-29 "受理登记不改写处理状态" 200 '"status":"PENDING"'
call POST "/api/seller/aftersales/$AS2/accept" "$TOKEN" ""
expect AS4-30 "重复受理被拒" 400 '售后申请已受理'
call POST "/api/aftersales/$AS2/withdraw" "$BT3" ""
expect AS4-31 "商家受理后买家不能撤回" 400 '已受理的售后申请不可撤回'

call POST "/api/seller/aftersales/$AS2/result" "$TOKEN" '{}'
expect AS4-32 "缺处理结果类型被拒" 400 '处理结果类型不能为空'
call POST "/api/seller/aftersales/$AS2/result" "$TOKEN" '{"resultType":"BAD","result":"结论"}'
expect AS4-33 "非法处理结果类型被拒" 400 '非法处理结果类型'
call POST "/api/seller/aftersales/$AS2/result" "$TOKEN" '{"resultType":"REFUND"}'
expect AS4-34 "缺处理结论被拒" 400 '处理结论不能为空'
call POST "/api/seller/aftersales/$AS2/result" "$TOKEN" '{"resultType":"REFUND","result":"已原路退款"}'
expect AS4-35 "退款结果录入成功" 200 '"status":"COMPLETED"'
expect AS4-36 "结果类型为 REFUND" 200 '"resultType":"REFUND"'
expect AS4-37 "处理结论永久保留" 200 '"result":"已原路退款"'
expect_order_status AS4-38 "售后退款不改订单状态" "$BT3" "$OA" COMPLETED
call GET "/api/products/$P_REFUND" ""
expect_num AS4-39 "退款不回补库存（仍 3）" stock 3
call POST /api/aftersales "$BT3" "{\"orderId\":$OA,\"orderItemId\":$ITEM_A,\"title\":\"完成后再申请\",\"description\":\"完成售后不能再次申请。\",\"imageUrls\":[]}"
expect AS4-40 "已完成售后的订单项不能再次申请" 400 '该订单项已完成售后'
call POST "/api/seller/aftersales/$AS2/result" "$TOKEN" '{"resultType":"REFUND","result":"重复处理"}'
expect AS4-41 "已完成申请不能重复录入结果" 400 '当前售后申请不可录入结果'
call POST "/api/seller/aftersales/$AS2/reject" "$TOKEN" '{"rejectReason":"重复驳回"}'
expect AS4-42 "已完成申请不能驳回" 400 '当前售后申请不可驳回'
call GET "/api/seller/aftersales?page=1&status=COMPLETED" "$TOKEN" ""
expect AS4-43 "卖家可按 COMPLETED 查询" 200 "\"afterSaleId\":$AS2"
call GET /api/seller/aftersales?page=1 "$TOKEN" ""
expect AS4-44 "卖家列表含已完成订单项" 200 '"resultType":"REFUND"'

# ---- 退货：库存回补但不自动上架 ----
call GET "/api/products/$P_RETURN" "$BT1" ""
expect AS4-45 "售罄自动下架商品对买家不可见" 404

call POST /api/aftersales "$BT3" "{\"orderId\":$OB,\"orderItemId\":$ITEM_B,\"title\":\"退货申请\",\"description\":\"收到瑕疵商品，申请退货。\",\"imageUrls\":[\"ret.jpg\"]}"
expect AS4-46 "退货申请创建成功" 200 '"status":"PENDING"'
AS3=$(json_num afterSaleId)
call POST "/api/seller/aftersales/$AS3/result" "$TOKEN" '{"resultType":"RETURN","result":"同意退货"}'
expect AS4-47 "退货结果录入成功" 200 '"status":"COMPLETED"'
expect AS4-48 "结果类型为 RETURN" 200 '"resultType":"RETURN"'
call GET "/api/seller/products?status=all&page=1&size=100" "$TOKEN" ""
expect AS4-49 "退货回补库存为 1 但不自动上架" 200 "\"id\":$P_RETURN,\"name\":\"冒烟4退货$TAIL\",\"status\":\"off_shelf\",\"stock\":1"
call PUT "/api/seller/products/$P_RETURN/stock" "$TOKEN" '{"stock":2,"reason":"售后退货手动补货"}'
expect AS4-50 "卖家手动调整库存后恢复在售" 200 '"stock":2,"status":"on_sale"'
call GET "/api/products/$P_RETURN" "$BT1" ""
expect_num AS4-51 "重新在售后买家可见且库存为 2" stock 2
expect_order_status AS4-52 "售后退货不改订单状态" "$BT3" "$OB" COMPLETED

# ---- 驳回：驳回后可再申请一次，第三次拦截 ----
call POST /api/aftersales "$BT3" "{\"orderId\":$OC,\"orderItemId\":$ITEM_C,\"title\":\"驳回测试\",\"description\":\"申请后由商家驳回。\",\"imageUrls\":[]}"
expect AS4-53 "驳回用例申请创建成功" 200 '"status":"PENDING"'
AS4=$(json_num afterSaleId)
call POST "/api/seller/aftersales/$AS4/reject" "$TOKEN" '{}'
expect AS4-54 "驳回原因必填" 400 '驳回原因不能为空'
call POST "/api/seller/aftersales/$AS4/reject" "$TOKEN" '{"rejectReason":"图片无法证明破损"}'
expect AS4-55 "商家驳回成功" 200 '"status":"REJECTED"'
expect AS4-56 "驳回原因返回" 200 '"rejectReason":"图片无法证明破损"'
call POST /api/aftersales "$BT3" "{\"orderId\":$OC,\"orderItemId\":$ITEM_C,\"title\":\"驳回后重提\",\"description\":\"驳回后允许再申请一次。\",\"imageUrls\":[]}"
expect AS4-57 "驳回后允许重新提交一次" 200 '"status":"PENDING"'
AS5=$(json_num afterSaleId)
call POST "/api/seller/aftersales/$AS5/reject" "$TOKEN" '{"rejectReason":"仍然不符合受理条件"}'
expect AS4-58 "第二次申请可再次驳回" 200 '"status":"REJECTED"'
call POST /api/aftersales "$BT3" "{\"orderId\":$OC,\"orderItemId\":$ITEM_C,\"title\":\"第三次申请\",\"description\":\"第三次申请应被拦截。\",\"imageUrls\":[]}"
expect AS4-59 "同一订单项申请次数达到上限" 400 '该订单项售后申请次数已达上限'
call POST "/api/aftersales/$AS5/withdraw" "$BT3" ""
expect AS4-60 "已驳回申请不能撤回" 400 '当前售后申请不可撤回'

# ---- 换货：不动库存、不动资金 ----
call POST /api/aftersales "$BT3" "{\"orderId\":$OD,\"orderItemId\":$ITEM_D,\"title\":\"换货申请\",\"description\":\"商品型号不符申请换货。\",\"imageUrls\":[]}"
expect AS4-61 "换货申请创建成功" 200 '"status":"PENDING"'
AS6=$(json_num afterSaleId)
call POST "/api/seller/aftersales/$AS6/result" "$TOKEN" '{"type":"EXCHANGE","conclusion":"已安排换货"}'
expect AS4-62 "换货可省略受理直接录入结果" 200 '"status":"COMPLETED"'
expect AS4-63 "结果类型为 EXCHANGE" 200 '"resultType":"EXCHANGE"'
expect AS4-64 "换货直接录入会标记受理" 200 '"accepted":true'
call GET "/api/products/$P_EXCHANGE" "$BT1" ""
expect_num AS4-65 "换货不改变库存（仍 1）" stock 1
expect_order_status AS4-66 "售后换货不改订单状态" "$BT3" "$OD" COMPLETED

call GET /api/aftersales/my?page=1 "$TOKEN" ""
expect AS4-67 "卖家 token 查买家售后被拒" 401 '未登录或登录已失效'

echo "=============================================================="
printf '通过 %d 项，失败 %d 项\n' "$PASS" "$FAIL"
if [ "$FAIL" -gt 0 ]; then
  echo "失败编号：$FAILED_IDS"
  exit 1
fi
exit 0
