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
};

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
  const lines = (o.items || []).map((it) => `
    <tr>
      <td class="col-name">${J4.esc(it.productName || ('商品 #' + it.productId))}</td>
      <td class="col-price">${J4.fmtMoney(it.unitPrice)}</td>
      <td class="col-qty">${J4.esc(it.quantity)}</td>
      <td class="col-subtotal">${J4.fmtMoney(Number(it.unitPrice) * Number(it.quantity))}</td>
    </tr>`).join('');
  const extra = [];
  if (o.shippingFee != null) extra.push(`<span class="kv-mini">运费 ${J4.fmtMoney(o.shippingFee)}</span>`);
  if (o.discountAmount != null && Number(o.discountAmount) > 0) extra.push(`<span class="kv-mini">优惠 -${J4.fmtMoney(o.discountAmount)}</span>`);
  box.innerHTML = `
    <div class="pay-order-head">
      <span class="order-no">订单号 ${J4.esc(o.orderNo)}</span>
      ${badge(o.status)}
      <span class="order-time">${J4.fmtTime(o.createdAt)}</span>
    </div>
    <table class="table cart-table">
      <thead><tr><th>商品</th><th>单价</th><th>数量</th><th>小计</th></tr></thead>
      <tbody>${lines}</tbody>
    </table>
    <div class="pay-total">
      ${extra.join('')}
      <span class="pay-total-amount">应付：<b>${J4.fmtMoney(o.totalAmount)}</b></span>
    </div>
    ${payable ? '' : `<div class="block-banner"><b>该订单当前不是「待支付」状态，不能发起支付。</b>支付成功后渠道固定、不可重复支付；如需查看订单请回订单页。</div>`}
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
async function findOrder(orderId) {
  let page = 1;
  let last = 1;
  do {
    const d = await J4.load('/api/orders/my?page=' + page);
    const items = (d && d.items) || [];
    if (orderId) {
      const hit = items.find((o) => String(o.orderId) === String(orderId));
      if (hit) return hit;
    } else {
      const hit = items.find((o) => o.status === 'PENDING_PAYMENT');
      if (hit) return hit;
    }
    last = (d && d.totalPages) || 1;
    page++;
  } while (page <= last && page <= 30);
  return null;
}

async function init() {
  if (!J4.requireBuyer('/pay.html')) return;
  try {
    state.order = await findOrder(J4.param('orderId'));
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
