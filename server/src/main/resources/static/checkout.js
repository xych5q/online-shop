/* 结算页逻辑（J3-3 · 迭代 3 · 挑战需求 B）
   依赖接口：
     GET  /api/cart            重新取条目名称与现价（购物车页经 sessionStorage 传 {productId,quantity} 勾选）
     POST /api/cart/validate   {items} → {ok,pass,blocked[],shortages[]}（只读预校验，G11/B.2.2-6）
     POST /api/orders          {items} → {ok,orderId,orderNo,status,totalAmount}（整单校验 + 同事务扣库存，W3-2）
   口径：
     - 任一商品缺货 / 已下架 → 整单拦截、订单不生成（B.2.3-3 / G16），提示文案与 OrderService 一致
     - 下单成功：已勾选条目移出购物车、未勾选保留（G13）
     - 价格不可变（FR-C11），金额以订单接口返回的 totalAmount 为最终值 */
const $ = (s) => document.querySelector(s);

let lines = [];   /* [{productId,name,unitPrice,quantity,subtotal}] */
let addresses = [];          /* 地址簿（GET /api/addresses，D4-3 已就绪） */
let selectedAddressId = '';  /* 选中地址 id；为空时按下单默认交易地点（旧口径） */
let memberLevel = '';        /* 当前会员等级（GET /api/orders/my 顶层 memberLevel） */
let firstOrder = false;      /* 是否新客首单：该买家还没有任何订单（total === 0） */
let pricingKnown = false;    /* 会员/首单信息是否取到（取不到时按普通客户、非首单预估并注明） */

/* 会员等级与是否首单：前端只认后端返回值，不自己按消费金额算档 */
async function loadPricingContext() {
  try {
    const d = await api('/api/orders/my?page=1');
    memberLevel = d.memberLevel || 'REGULAR';
    firstOrder = Number(d.total || 0) === 0;
    pricingKnown = true;
  } catch (e) {
    memberLevel = 'REGULAR';
    firstOrder = false;
    pricingKnown = false;
  }
}

/* 结算前金额预估：规则与后端 OrderPricingService 一致（J4.quotePricing），最终以下单结果为准 */
function checkoutQuote() {
  return J4.quotePricing(totalOf(), { memberLevel: memberLevel || 'REGULAR', firstOrder });
}

function renderPriceBreakdown() {
  const q = checkoutQuote();
  const cfg = J4.pricingConfig();
  const lv = q.memberLevel;
  const offTxt = lv.discount < 1
    ? `${lv.label} ${(lv.discount * 10).toFixed(1).replace(/\.0$/, '')} 折`
    : `${lv.label} · 无折扣`;
  const shipTxt = q.freeShipping
    ? `已满 ￥${cfg.freeShippingThreshold} 免运费`
    : `未满 ￥${cfg.freeShippingThreshold}，收 ￥${cfg.shippingFee.toFixed(2)}`;
  const rows = [
    ['商品金额', `￥${fmtPrice(q.goodsAmount)}`, ''],
    [`会员折扣（${offTxt}）`, q.memberDiscount > 0 ? `−￥${fmtPrice(q.memberDiscount)}` : '￥0.00', q.memberDiscount > 0 ? 'pb-minus' : ''],
    [`新客首单立减${firstOrder ? '' : '（仅新客首单可享）'}`, firstOrder ? `−￥${fmtPrice(q.firstOrderDiscount)}` : '不适用', firstOrder ? 'pb-minus' : 'pb-muted'],
    [`运费（满 ￥${cfg.freeShippingThreshold} 免运费）`, `￥${fmtPrice(q.shippingFee)}（${shipTxt}）`, ''],
  ];
  return `
    <div class="price-breakdown">
      <div class="pb-title">金额明细</div>
      ${rows.map(([k, v, cls]) => `<div class="pb-row ${cls}"><span>${esc(k)}</span><b>${esc(v)}</b></div>`).join('')}
      <div class="pb-row pb-total"><span>预计应付</span><b>￥${fmtPrice(q.payable)}</b></div>
      <div class="pb-note">${pricingKnown
        ? '按当前会员等级与首单规则预估，最终以下单结果为准。'
        : '未获取到会员信息，按普通客户、非首单预估，最终以下单结果为准。'}</div>
    </div>`;
}

/* 收货地址选择区：默认选中默认地址；没有地址时提示按下单默认地点 */
function renderAddr() {
  const box = $('#checkoutAddr');
  if (!box) return;
  if (!addresses.length) {
    box.innerHTML = `<div class="hint" style="margin-bottom:10px">
      还没有收货地址，将按账号默认交易地点下单。可 <a href="/address.html">去添加收货地址</a>（最多 10 个）。
    </div>`;
    return;
  }
  box.innerHTML = `
    <div class="form" style="margin-bottom:12px">
      <div>
        <label>收货地址（整单共用一个）</label>
        <select id="addrSelect">
          ${addresses.map((a) => `<option value="${esc(a.id)}" ${String(a.id) === String(selectedAddressId) ? 'selected' : ''}>
            ${esc(a.receiver)} ${esc(a.phone)}　${esc(a.fullText || (a.province + a.city + a.detail))}${a.defaultAddress ? '（默认）' : ''}
          </option>`).join('')}
        </select>
        <div class="hint">下单时把该地址抄进订单快照，之后改地址或删地址不影响已下单。可 <a href="/address.html">管理收货地址</a>。</div>
      </div>
    </div>`;
  const sel = $('#addrSelect');
  if (sel) sel.addEventListener('change', () => { selectedAddressId = sel.value; });
}

async function loadAddresses() {
  try {
    const d = await api('/api/addresses');
    addresses = (d && d.items) || [];
    const def = addresses.find((a) => a.defaultAddress) || addresses[0];
    selectedAddressId = def ? String(def.id) : '';
  } catch (e) {
    addresses = [];
    selectedAddressId = '';
  }
  renderAddr();
}

function toast(msg, type) {
  const t = $('#toast');
  t.textContent = msg;
  t.className = 'toast show ' + (type || '');
  clearTimeout(t._timer);
  t._timer = setTimeout(() => (t.className = 'toast'), 2600);
}

function esc(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[c]));
}

function fmtPrice(v) {
  return Number(v).toFixed(2);
}

function totalOf() {
  return lines.reduce((sum, it) => sum + Number(it.unitPrice) * it.quantity, 0);
}

async function api(path, opts) {
  const headers = {};
  const tk = buyerToken();
  if (tk) headers['X-Token'] = tk;
  if (opts && opts.body) headers['Content-Type'] = 'application/json';
  const res = await fetch(path, {
    headers,
    method: (opts && opts.method) || 'GET',
    body: opts && opts.body ? JSON.stringify(opts.body) : undefined,
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.error || '请求失败');
    err.status = res.status;
    err.data = data;
    throw err;
  }
  return data;
}

function payloadItems() {
  return lines.map((it) => ({ productId: it.productId, quantity: it.quantity }));
}

function renderEmpty(msg, linkHtml) {
  $('#checkoutBody').innerHTML = `<div class="empty">${msg}${linkHtml || ''}</div>`;
  $('#checkoutOps').style.display = 'none';
}

/* 明细表（结算页允许显示合计；购物车页按 G12 不显示） */
function renderDetail() {
  $('#checkoutBody').innerHTML = `
    <table class="table cart-table">
      <thead><tr><th>商品</th><th>单价</th><th>数量</th><th>小计</th></tr></thead>
      <tbody>
        ${lines.map((it) => `
          <tr>
            <td class="col-name"><a href="/product.html?id=${esc(it.productId)}" class="cart-name">${esc(it.name)}</a></td>
            <td class="col-price">￥${fmtPrice(it.unitPrice)}</td>
            <td class="col-qty">${esc(it.quantity)}</td>
            <td class="col-subtotal">￥${fmtPrice(Number(it.unitPrice) * it.quantity)}</td>
          </tr>`).join('')}
      </tbody>
    </table>
    ${renderPriceBreakdown()}
  `;
  $('#checkoutOps').style.display = '';
  $('#checkoutOps').innerHTML = `
    <div class="cart-ops">
      <span class="muted">共 ${lines.length} 种商品</span>
      <span style="flex:1"></span>
      <button type="button" class="btn btn-outline" id="backCartBtn">返回购物车</button>
      <button type="button" class="btn btn-primary" id="placeOrderBtn">提交订单</button>
    </div>
  `;
  $('#backCartBtn').addEventListener('click', () => { location.href = '/cart.html'; });
  $('#placeOrderBtn').addEventListener('click', placeOrder);
}

/* 整单拦截提示（与 W3-2 OrderService 的拒绝口径一致）：分「已下架」与「库存不足」两组列出 */
function renderBlocked(blocked, shortages) {
  const row = (b) => `<li>${esc(b.name || ('商品 #' + b.productId))}
    ${b.reason === 'NOT_FOUND' ? '（商品不存在）' : '（已下架' + (b.offShelfReason === 'SOLD_OUT' ? '，售罄' : '') + '）'}</li>`;
  const short = (s) => `<li>${esc(s.name)}：需要 ${esc(s.required)} 件，仅剩 ${esc(s.available)} 件</li>`;
  $('#checkoutBody').insertAdjacentHTML('beforeend', `
    <div class="block-banner">
      <b>本次结算未提交，订单未生成。</b>以下商品存在不可结算项，请调整购物车后重试（整单校验：任一商品不足，整单不生效）：
      ${blocked.length ? `<ul>${blocked.map(row).join('')}</ul>` : ''}
      ${shortages.length ? `<ul>${shortages.map(short).join('')}</ul>` : ''}
    </div>
  `);
  const btn = $('#placeOrderBtn');
  if (btn) btn.disabled = false;
}

/* 下单：先只读预校验给出即时提示，再真正下单；最终以后端整单校验为准 */
async function placeOrder() {
  const btn = $('#placeOrderBtn');
  btn.disabled = true;
  try {
    const v = await api('/api/cart/validate', { method: 'POST', body: { items: payloadItems() } });
    if (v && v.pass === false) {
      document.querySelectorAll('.block-banner').forEach((el) => el.remove());
      renderBlocked(v.blocked || [], v.shortages || []);
      return;
    }
    const orderBody = { items: payloadItems() };
    if (selectedAddressId) orderBody.addressId = Number(selectedAddressId);
    const data = await api('/api/orders', { method: 'POST', body: orderBody });
    sessionStorage.removeItem('checkout_items');
    const statusLabel = (typeof J4Enum !== 'undefined') ? J4Enum.orderStatus(data.status).label : '待支付';
    /* 下单成功：预估明细与后端实付一致时，把优惠拆开展示 */
    const q = checkoutQuote();
    const matched = Math.abs(q.payable - Number(data.totalAmount)) < 0.005;
    const priceLine = matched
      ? `商品金额 ￥${fmtPrice(q.goodsAmount)}`
        + (q.memberDiscount > 0 ? ` − 会员折扣 ￥${fmtPrice(q.memberDiscount)}` : '')
        + (q.firstOrderDiscount > 0 ? ` − 新客首单 ￥${fmtPrice(q.firstOrderDiscount)}` : '')
        + (q.shippingFee > 0 ? ` + 运费 ￥${fmtPrice(q.shippingFee)}` : `（已满 ￥${J4.pricingConfig().freeShippingThreshold}，免运费）`)
        + ` = 实付 ￥${fmtPrice(q.payable)}<br>`
      : '';
    $('#checkoutBody').innerHTML = `
      <div class="ok-banner">
        <b>下单成功。</b>
        订单号：${esc(data.orderNo)}（状态：${esc(statusLabel)}）<br>
        ${priceLine}
        应付金额：￥${fmtPrice(data.totalAmount)}，请到支付页选择渠道完成模拟支付。<br><br>
        <a class="btn btn-primary btn-sm" href="/pay.html?orderId=${esc(data.orderId)}">去支付 →</a>　
        <a class="back-link" href="/orders.html">查看我的订单</a>　
        <a class="back-link" href="/">继续挑选商品</a>　
        <a class="back-link" href="/cart.html">返回购物车（未结算商品已保留）</a>
      </div>
    `;
    $('#checkoutOps').style.display = 'none';
    toast('下单成功，请完成支付', 'ok');
  } catch (e) {
    /* 后端整单拦截（400）：G11/B.2.3-3，整单不生效、库存不变 */
    document.querySelectorAll('.block-banner').forEach((el) => el.remove());
    $('#checkoutBody').insertAdjacentHTML('beforeend', `
      <div class="block-banner"><b>${esc(e.message)}</b>（整单校验未通过，订单未生成，购物车未变化）</div>
    `);
    btn.disabled = false;
  }
}

async function init() {
  if (!buyerToken()) {
    renderEmpty('未登录或登录已失效<br>', '<a class="back-link" href="/login.html?next=%2Fcheckout.html">去登录</a>');
    return;
  }
  /* 购物车页传来的勾选明细 */
  let picked = [];
  try {
    picked = JSON.parse(sessionStorage.getItem('checkout_items') || '[]');
  } catch (e) {
    picked = [];
  }
  if (!Array.isArray(picked) || !picked.length) {
    renderEmpty('没有待结算的商品。<br>', '<a class="back-link" href="/cart.html">去购物车勾选商品</a>');
    return;
  }
  try {
    const data = await api('/api/cart');
    const cart = data.items || [];
    lines = picked
      .map((p) => {
        const src = cart.find((it) => String(it.productId) === String(p.productId));
        /* 勾选后又从购物车移除 / 转收藏的条目不再结算 */
        return src ? { productId: src.productId, name: src.name, unitPrice: src.unitPrice, quantity: p.quantity } : null;
      })
      .filter(Boolean);
    if (!lines.length) {
      sessionStorage.removeItem('checkout_items');
      renderEmpty('勾选的商品已不在购物车中。<br>', '<a class="back-link" href="/cart.html">重新去购物车勾选</a>');
      return;
    }
    await loadAddresses();
    await loadPricingContext();
    renderDetail();
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      renderEmpty('登录已失效，请重新登录<br>', '<a class="back-link" href="/login.html?next=%2Fcheckout.html">去登录</a>');
      return;
    }
    renderEmpty(esc(e.message));
  }
}

init();
