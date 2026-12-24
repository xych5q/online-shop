/* 支付页逻辑（迭代 4 · J4-1 · 挑战需求 C）
   口径（FR-P2、C1 至 C4）：
     - 进入支付页才选渠道，三种渠道：银行卡与信用卡 / 支付宝 / 微信
     - 支付成功前可换渠道、可重试不限次；成功后渠道固定、不可重复支付
     - 卡号输入框仅作演示占位，不校验、不提交、不保存
     - 成功与失败两种结果都能从页面演示（勾选「模拟一次支付失败」走失败分支）
   接口（2026-12-15 已合入 develop · OrderController / OrderService.pay）：
     POST /api/orders/{id}/pay   {channel:"BANK_CARD|ALIPAY|WECHAT", simulateFailure?:true}
       成功 → {ok:true, orderId, status:"PAID", payment:{channel, serialNo, paidAt, amount}}
       失败 → {ok:false, error:"PAYMENT_FAILED", reason, status:"PENDING_PAYMENT"}（HTTP 200）
     订单摘要：没有单查接口，从 GET /api/orders/my 逐页查找 orderId。
   枚举名一律走 J4Enum.paymentMethod()，后端定稿后只改 enums.js 一处。 */

const $ = (s) => document.querySelector(s);

const state = {
  order: null,
  channel: '',      /* 用户选的渠道，成功前可改 */
  phase: 'idle',    /* idle / paying / success / failed */
  memberLevel: '',  /* 当前会员等级（GET /api/orders/my 顶层） */
  firstOrder: false /* 本单是否该买家的第一笔订单（用于拆分新客首单立减） */
};

/* 优惠明细：优先按规则拆分（与后端 discountAmount / shippingFee 对账一致才拆），
   对不上就只展示「优惠合计」，不编造明细 */
function renderPricePanel(o) {
  const b = J4.orderBreakdown(o, { memberLevel: state.memberLevel || 'REGULAR', firstOrder: state.firstOrder });
  const cfg = J4.pricingConfig();
  const lv = b.memberLevel || J4Enum.memberLevel('REGULAR');
  const offTxt = lv.discount < 1 ? `${lv.label} ${(lv.discount * 10).toFixed(1).replace(/\.0$/, '')} 折` : `${lv.label} · 无折扣`;
  const rows = [];
  rows.push(`<div class="pb-row"><span>商品金额</span><b>${J4.fmtMoney(b.goodsAmount)}</b></div>`);
  if (b.matched) {
    if (b.memberDiscount > 0) rows.push(`<div class="pb-row pb-minus"><span>会员折扣（${J4.esc(offTxt)}）</span><b>−${J4.fmtMoney(b.memberDiscount)}</b></div>`);
    if (b.firstOrderDiscount > 0) rows.push(`<div class="pb-row pb-minus"><span>新客首单立减</span><b>−${J4.fmtMoney(b.firstOrderDiscount)}</b></div>`);
    rows.push(`<div class="pb-row"><span>运费（满 ${J4.fmtMoney(cfg.freeShippingThreshold)} 免运费）</span><b>${b.freeShipping ? '￥0.00（免运费）' : J4.fmtMoney(b.shippingFee)}</b></div>`);
  } else {
    if (b.backendDiscount > 0) rows.push(`<div class="pb-row pb-minus"><span>优惠合计</span><b>−${J4.fmtMoney(b.backendDiscount)}</b></div>`);
    rows.push(`<div class="pb-row"><span>运费</span><b>${J4.fmtMoney(b.backendShipping)}</b></div>`);
  }
  rows.push(`<div class="pb-row pb-total"><span>应付</span><b>${J4.fmtMoney(o.totalAmount)}</b></div>`);
  const note = !b.matched
    ? '优惠按订单实付口径展示（订单接口未返回逐项明细时只显示合计）。'
    : (b.firstOrderDiscount > 0 ? '已享新客首单立减，仅第一笔订单可享。' : '会员折扣与运费按当前会员等级展示。');
  return `<div class="price-breakdown">${rows.join('')}<div class="pb-note">${J4.esc(note)}</div></div>`;
}

function badge(status) {
  const m = J4Enum.orderStatus(status);
  return `<span class="order-badge ${m.cls}">${J4.esc(m.label)}</span>`;
}

/* ---------- 订单摘要 ---------- */
function renderSummary() {
  const o = state.order;
  const box = $('#paySummary');
  if (!o) {
    box.innerHTML = '<div class="empty">没有找到待支付的订单。<br><a class="back-link" href="/orders.html">去我的订单看看</a></div>';
    $('#channelCard').style.display = 'none';
    return;
  }
  const payable = o.status === 'PENDING_PAYMENT';
  const lv = J4Enum.memberLevel(state.memberLevel || (o.memberLevel || 'REGULAR'));
  const offTxt = lv.discount < 1 ? `${(lv.discount * 10).toFixed(1).replace(/\.0$/, '')} 折` : '原价（无折扣）';
  const lines = (o.items || []).map((it) => `
    <tr>
      <td class="col-name">${J4.esc(it.productName || ('商品 #' + it.productId))}</td>
      <td class="col-price">${J4.fmtMoney(it.unitPrice)}</td>
      <td class="col-qty">${J4.esc(it.quantity)}</td>
      <td class="col-subtotal">${J4.fmtMoney(Number(it.unitPrice) * Number(it.quantity))}</td>
    </tr>`).join('');
  box.innerHTML = `
    <div class="pay-order-head">
      <span class="order-no">订单号 ${J4.esc(o.orderNo)}</span>
      ${badge(o.status)}
      <span class="order-time">${J4.fmtTime(o.createdAt)}</span>
    </div>
    <div class="member-bar" style="margin:10px 0 12px;padding:8px 12px">
      <span class="mem-badge mem-${J4.esc(lv.key.toLowerCase())}">${J4.esc(lv.label)}</span>
      <span class="mem-item">会员折扣 <b>${J4.esc(offTxt)}</b></span>
      <span class="mem-item">售后无忧期 <b>${lv.afterSaleDays} 天</b></span>
      ${state.firstOrder ? `<span class="mem-tag">本单为首单，可享新客立减 ${J4.fmtMoney(J4.pricingConfig().firstOrderDiscount)}</span>` : ''}
    </div>
    <table class="table cart-table">
      <thead><tr><th>商品</th><th>单价</th><th>数量</th><th>小计</th></tr></thead>
      <tbody>${lines}</tbody>
    </table>
    ${renderPricePanel(o)}
    ${payable ? '' : `<div class="block-banner" style="margin-top:12px"><b>该订单当前不是「待支付」状态，不能发起支付。</b>支付成功后渠道固定、不可重复支付；如需查看订单请回订单页。</div>`}
  `;
  $('#payAmount').textContent = J4.fmtMoney(o.totalAmount);
  if (!payable) $('#channelCard').style.display = 'none';
}

/* ---------- 渠道选择 ---------- */
function renderChannels() {
  const box = $('#payChannels');
  box.innerHTML = J4Enum.payment.order.map((key) => {
    const m = J4Enum.payment.meta[key];
    const on = state.channel === key;
    return `
      <button type="button" class="pay-channel${on ? ' active' : ''}" data-channel="${J4.esc(key)}">
        <span class="pay-channel-name">${J4.esc(m.label)}</span>
        <span class="pay-channel-hint">${J4.esc(m.hint)}</span>
        <span class="pay-channel-check">${on ? '已选' : '选择'}</span>
      </button>`;
  }).join('');
  box.querySelectorAll('[data-channel]').forEach((btn) => {
    btn.addEventListener('click', () => selectChannel(btn.dataset.channel));
  });
  /* 卡号输入框只对银行卡渠道出现，且只作占位 */
  $('#cardForm').style.display = state.channel === 'BANK_CARD' ? '' : 'none';
}

function selectChannel(key) {
  if (state.phase === 'paying' || state.phase === 'success') return;
  state.channel = key;
  renderChannels();
  updateHint();
}

function updateHint() {
  const hint = $('#payHint');
  if (!state.channel) {
    hint.innerHTML = '请先选择支付渠道。支付成功前可以随时更换渠道，失败可重试、不限次数。';
    return;
  }
  const m = J4Enum.paymentMethod(state.channel);
  hint.innerHTML = `当前渠道：<b>${J4.esc(m.label)}</b>。支付成功前可更换渠道，失败可重试、不限次数；支付成功后渠道固定。`;
}

/* ---------- 支付 ---------- */
function failReasonText(d) {
  const r = (d && (d.reason || d.error)) || '';
  if (r === 'PAYMENT_FAILED' || r === 'MOCK_PAYMENT_FAILED') return '支付渠道返回失败（模拟支付失败）';
  return r || '支付失败';
}

async function doPay() {
  if (state.phase === 'paying' || state.phase === 'success') return;
  if (!state.channel) {
    J4.toast('请先选择支付渠道', 'err');
    return;
  }
  state.phase = 'paying';
  const btn = $('#payBtn');
  btn.disabled = true;
  btn.textContent = '支付中…';
  const body = { channel: state.channel };
  if ($('#simulateFail') && $('#simulateFail').checked) body.simulateFailure = true;
  try {
    const d = await J4.submit('/api/orders/' + state.order.orderId + '/pay', { method: 'POST', body });
    if (d && d.ok === false) {
      state.phase = 'failed';
      btn.disabled = false;
      btn.textContent = '立即支付';
      renderFail(failReasonText(d));
      return;
    }
    state.phase = 'success';
    if (d && d.status) state.order.status = d.status;
    renderSuccess(d || {});
  } catch (e) {
    state.phase = 'failed';
    btn.disabled = false;
    btn.textContent = '立即支付';
    const msg = !e.status ? '网络异常，本次未真正支付。' : e.message;
    renderFail(msg);
  }
}

function renderSuccess(d) {
  const p = d.payment || {};
  const channel = p.channel || state.channel;
  const m = J4Enum.paymentMethod(channel);
  $('#channelCard').style.display = 'none';
  $('#resultTitle').textContent = '支付成功';
  $('#resultBody').innerHTML = `
    <div class="ok-banner">
      <b>支付成功。</b>
      订单号 ${J4.esc(state.order.orderNo)}，状态已变为「已支付」，等待商家确认。<br>
      支付渠道：${J4.esc(m.label)}（成功后渠道固定，不可更换）<br>
      ${p.serialNo ? '支付流水号：' + J4.esc(p.serialNo) + '<br>' : ''}
      ${p.paidAt ? '支付时间：' + J4.fmtTime(p.paidAt) + '<br>' : ''}
      支付金额：${J4.fmtMoney(p.amount != null ? p.amount : state.order.totalAmount)}
    </div>
    <div class="actions">
      <a class="btn btn-primary" href="/orders.html">查看我的订单</a>
      <a class="btn btn-outline" href="/aftersale.html">售后入口</a>
    </div>`;
  $('#resultCard').style.display = '';
  J4.toast('支付成功', 'ok');
}

function renderFail(msg) {
  $('#resultTitle').textContent = '支付失败';
  $('#resultBody').innerHTML = `
    <div class="block-banner">
      <b>支付未完成。</b>${J4.esc(msg)}<br>
      订单状态仍为「待支付」，未扣款。可以重试（不限次数），也可以更换渠道后再支付。
    </div>
    <div class="actions">
      <button type="button" class="btn btn-primary" id="retryBtn">重新支付（${J4.esc(J4Enum.paymentMethod(state.channel).label)}）</button>
      <button type="button" class="btn btn-outline" id="switchBtn">更换支付渠道</button>
      <a class="btn btn-ghost" href="/orders.html">返回我的订单</a>
    </div>`;
  $('#resultCard').style.display = '';
  $('#retryBtn').addEventListener('click', () => {
    if ($('#simulateFail')) $('#simulateFail').checked = false;
    state.phase = 'idle';
    $('#resultCard').style.display = 'none';
    doPay();
  });
  $('#switchBtn').addEventListener('click', () => {
    state.phase = 'idle';
    if ($('#simulateFail')) $('#simulateFail').checked = false;
    $('#resultCard').style.display = 'none';
    $('#channelCard').style.display = '';
    updateHint();
  });
}

/* ---------- 初始化 ---------- */
/* 订单摘要没有单查接口：翻页拉 /api/orders/my 找到目标订单，同时带回会员等级；
   首单 = 全部订单中下单时间最早的一笔（已取消订单也占位，与后端 firstOrder 口径一致） */
async function findOrder(orderId) {
  const all = [];
  let page = 1;
  let last = 1;
  let memberLevel = 'REGULAR';
  do {
    const d = await J4.load('/api/orders/my?page=' + page);
    if (d && d.memberLevel) memberLevel = d.memberLevel;
    ((d && d.items) || []).forEach((o) => all.push(o));
    last = (d && d.totalPages) || 1;
    page++;
  } while (page <= last && page <= 30);
  let hit = null;
  if (orderId) {
    hit = all.find((o) => String(o.orderId) === String(orderId)) || null;
  } else {
    hit = all.find((o) => o.status === 'PENDING_PAYMENT') || null;
  }
  if (!hit) return null;
  let earliest = hit;
  all.forEach((o) => {
    const a = new Date(o.createdAt).getTime();
    const b = new Date(earliest.createdAt).getTime();
    if (!Number.isNaN(a) && (Number.isNaN(b) || a < b)) earliest = o;
  });
  return { order: hit, memberLevel, firstOrder: String(earliest.orderId) === String(hit.orderId) };
}

async function init() {
  if (!J4.requireBuyer('/pay.html')) return;
  try {
    const found = await findOrder(J4.param('orderId'));
    state.order = found ? found.order : null;
    state.memberLevel = found ? found.memberLevel : 'REGULAR';
    state.firstOrder = found ? found.firstOrder : false;
  } catch (e) {
    if (e.status === 401) {
      if (typeof clearBuyerSession === 'function') clearBuyerSession();
      $('#paySummary').innerHTML = '登录已失效，请重新登录<br><a class="back-link" href="/login.html?next=%2Fpay.html">去登录</a>';
      return;
    }
    $('#paySummary').innerHTML = `<div class="empty">${J4.esc(e.message)}</div>`;
    return;
  }
  renderSummary();
  if (!state.order || state.order.status !== 'PENDING_PAYMENT') return;
  renderChannels();
  updateHint();
  $('#payBtn').addEventListener('click', doPay);
}

init();
