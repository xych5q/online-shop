/* 我的订单页逻辑（迭代 4 · J4-1：订单 7 状态 + 支付 / 取消 / 确认收货 / 物流）
   ----------------------------------------------------------------------------
   状态与动作全部走 enums.js（J4Enum.orderStatus），与后端 Order.Status 8 值一致：
     PLACED → PENDING_PAYMENT → PAID → CONFIRMED → PREPARED → SHIPPING → COMPLETED，
     另有终态 CANCELLED。
   接口（2026-12-15 已合入 develop）：
     GET  /api/orders/my?page=n             每页 10 条、下单时间倒序
     POST /api/orders/{id}/cancel           前五态可取消；已支付订单取消原路退款
     POST /api/orders/{id}/confirm-receipt  仅 SHIPPING 可调用，不要求物流已签收
     GET  /api/orders/{orderId}/shipment    未发货返回待发货视图，已签收后轨迹保留可查
   ---------------------------------------------------------------------------- */
const $ = (s) => document.querySelector(s);

function $$(s) { return Array.from(document.querySelectorAll(s)); }

const state = { page: 1, total: 0, items: [], totalPages: 1, memberLevel: '' };

const PAID_STATES = ['PAID', 'CONFIRMED', 'PREPARED'];

/* 会员等级与折扣只认后端返回的 memberLevel（GET /api/orders/my 顶层），前端不按消费金额算档 */
function renderMember() {
  const box = $('#memberLine');
  if (!box) return;
  if (!state.memberLevel) { box.innerHTML = ''; return; }
  const m = J4Enum.memberLevel(state.memberLevel);
  const key = String(m.key || 'REGULAR').toLowerCase();
  const off = m.discount < 1 ? `${(m.discount * 10).toFixed(1).replace(/\.0$/, '')} 折` : '原价（无折扣）';
  const cfg = J4.pricingConfig();
  box.innerHTML = `
    <span class="mem-badge mem-${J4.esc(key)}">${J4.esc(m.label)}</span>
    <span class="mem-item">会员折扣 <b>${J4.esc(off)}</b></span>
    <span class="mem-item">售后无忧期 <b>${m.afterSaleDays} 天</b></span>
    <span class="mem-rule">满 ￥${cfg.freeShippingThreshold} 免运费 · 新客首单立减 ￥${cfg.firstOrderDiscount} · 等级按累计消费判定</span>`;
}

function statusBadge(status) {
  const m = J4Enum.orderStatus(status);
  return `<span class="order-badge ${m.cls}"${m.known ? '' : ' title="未识别的订单状态"'}>${J4.esc(m.label)}</span>`;
}

/* 按状态出动作按钮（哪些动作由 enums.js 的 actions 决定，改口径只改那一处） */
function actionHtml(o) {
  const m = J4Enum.orderStatus(o.status);
  return m.actions.map((a) => {
    if (a === 'pay') {
      return `<a class="btn btn-primary btn-sm" href="/pay.html?orderId=${encodeURIComponent(o.orderId)}">去支付</a>`;
    }
    if (a === 'cancel') {
      return `<button type="button" class="btn btn-outline btn-sm" data-cancel="${J4.esc(o.orderId)}">取消订单</button>`;
    }
    if (a === 'receipt') {
      return `<button type="button" class="btn btn-primary btn-sm" data-receipt="${J4.esc(o.orderId)}">确认收货</button>`;
    }
    if (a === 'logistics') {
      return `<button type="button" class="btn btn-ghost btn-sm" data-ship="${J4.esc(o.orderId)}">查看物流</button>`;
    }
    if (a === 'aftersale') {
      return `<a class="btn btn-outline btn-sm" href="/aftersale.html">申请售后</a>`;
    }
    return '';
  }).join('');
}

/* 订单金额明细：按当前会员等级 + 是否首单推算，并与后端 discountAmount / shippingFee 对账；
   一致才逐项展示（会员折扣 / 新客首单立减 / 运费），对不上只显示「优惠合计」，不编造明细 */
function renderOrder(o, isFirstOrder) {
  const m = J4Enum.orderStatus(o.status);
  const cancelled = o.status === 'CANCELLED';
  const addr = o.shippingAddress;
  const addrText = addr
    ? `${[addr.province, addr.city, addr.detail].filter(Boolean).join(' ')}（${addr.receiver} ${addr.phone}）`
    : '未填写收货地址（发货前需补全）';
  const addressEditable = o.addressEditable !== undefined
    ? !!o.addressEditable
    : ['PLACED', 'PENDING_PAYMENT', 'PAID', 'CONFIRMED', 'PREPARED'].includes(o.status);
  const b = J4.orderBreakdown(o, {
    memberLevel: state.memberLevel || 'REGULAR',
    firstOrder: !!isFirstOrder,
  });
  const cfg = J4.pricingConfig();
  const lv = b.memberLevel || J4Enum.memberLevel('REGULAR');
  const offTxt = lv.discount < 1 ? `${lv.label} ${(lv.discount * 10).toFixed(1).replace(/\.0$/, '')} 折` : `${lv.label} · 无折扣`;
  const segs = [`<span class="op-seg">商品金额 <b>${J4.fmtMoney(b.goodsAmount)}</b></span>`];
  let firstTag = '';
  if (b.matched) {
    if (b.memberDiscount > 0) segs.push(`<span class="op-seg op-minus">会员折扣（${J4.esc(offTxt)}）<b>−${J4.fmtMoney(b.memberDiscount)}</b></span>`);
    if (b.firstOrderDiscount > 0) {
      segs.push(`<span class="op-seg op-minus">新客首单立减<b>−${J4.fmtMoney(b.firstOrderDiscount)}</b></span>`);
      firstTag = '<span class="order-tag">新客首单</span>';
    }
    segs.push(`<span class="op-seg">运费 <b>${b.freeShipping ? `￥0.00<span class="op-sub">（满 ￥${cfg.freeShippingThreshold} 免运费）</span>` : J4.fmtMoney(b.shippingFee)}</b></span>`);
  } else {
    if (b.backendDiscount > 0) segs.push(`<span class="op-seg op-minus">优惠合计<b>−${J4.fmtMoney(b.backendDiscount)}</b></span>`);
    segs.push(`<span class="op-seg">运费 <b>${J4.fmtMoney(b.backendShipping)}</b></span>`);
  }
  return `
    <div class="order-card${cancelled ? ' order-cancelled' : ''}" data-id="${J4.esc(o.orderId)}">
      <div class="order-head">
        <span class="order-no">订单号 ${J4.esc(o.orderNo)}</span>
        ${statusBadge(o.status)}
        ${firstTag}
        <span class="order-time">${J4.fmtTime(o.createdAt)}</span>
        <span style="flex:1"></span>
        <span class="order-amount"><small>实付</small> ￥${J4.fmtPrice(o.totalAmount)}</span>
      </div>
      <div class="order-items">
        ${(o.items || []).map((it) => `
          <div class="order-line">
            <a href="/product.html?id=${J4.esc(it.productId)}" class="cart-name">${J4.esc(it.productName || ('商品 #' + it.productId))}</a>
            <span class="muted">× ${J4.esc(it.quantity)}　单价 ￥${J4.fmtPrice(it.unitPrice)}</span>
          </div>`).join('')}
      </div>
      <div class="order-address">
        <span class="addr-label">收货地址</span>
        <span class="addr-value">${J4.esc(addrText)}</span>
        ${addressEditable
          ? `<button type="button" class="btn btn-ghost btn-sm" data-address="${J4.esc(o.orderId)}">${addr ? '修改地址' : '填写地址'}</button>`
          : '<span class="addr-locked">已锁定</span>'}
      </div>
      <div class="order-price">${segs.join('')}</div>
      <div class="order-foot">
        <span class="muted">${J4.esc(m.note || '')}</span>
        <span style="flex:1"></span>
        <span class="order-actions">${actionHtml(o)}</span>
      </div>
    </div>
  `;
}

function renderPage() {
  const body = $('#ordersBody');
  const pager = $('#pager');
  if (!state.items.length) {
    body.innerHTML = '<div class="empty">还没有订单<br><a class="back-link" href="/">去首页挑选商品</a></div>';
    pager.innerHTML = '';
    return;
  }
  const totalPages = Math.max(state.totalPages || Math.ceil(state.total / 10), 1);
  /* 订单按下单时间倒序：最后一页最后一条就是该买家的第一笔订单（首单立减判定口径） */
  const onLastPage = state.page >= totalPages;
  body.innerHTML = state.items
    .map((o, idx) => renderOrder(o, onLastPage && idx === state.items.length - 1))
    .join('');
  pager.innerHTML = `
    <span>共 ${state.total} 单 · 第 ${state.page} / ${totalPages} 页</span>
    <button class="btn btn-ghost btn-sm" id="prevPage" ${state.page <= 1 ? 'disabled' : ''}>上一页</button>
    <button class="btn btn-ghost btn-sm" id="nextPage" ${state.page >= totalPages ? 'disabled' : ''}>下一页</button>
  `;
  $('#prevPage').addEventListener('click', () => { state.page--; loadOrders(); });
  $('#nextPage').addEventListener('click', () => { state.page++; loadOrders(); });
}

async function loadOrders() {
  if (!buyerToken() && !J4.mockActive()) {
    $('#ordersBody').innerHTML = '未登录或登录已失效<br><a class="back-link" href="/login.html?next=%2Forders.html">去登录</a>';
    $('#pager').innerHTML = '';
    return;
  }
  try {
    const data = await J4.load('/api/orders/my?page=' + state.page);
    state.page = data.page || state.page;
    state.total = data.total || 0;
    state.totalPages = data.totalPages || 1;
    state.items = data.items || [];
    state.memberLevel = data.memberLevel || '';
    renderMember();
    renderPage();
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      $('#ordersBody').innerHTML = '登录已失效，请重新登录<br><a class="back-link" href="/login.html?next=%2Forders.html">去登录</a>';
      $('#pager').innerHTML = '';
      return;
    }
    $('#ordersBody').innerHTML = `<div class="empty">${J4.esc(e.message)}</div>`;
  }
}

/* 买家取消（前五态；已支付订单取消时后端原路退款并写退款流水号） */
async function cancelOrder(orderId, btn) {
  const o = state.items.find((x) => String(x.orderId) === String(orderId));
  const paid = o && PAID_STATES.includes(o.status);
  const msg = paid
    ? '确认取消该订单？已支付订单取消后整单作废、款项原路退回，商品回补库存，此操作不可恢复。'
    : '确认取消该订单？取消后整单作废、商品回补库存，此操作不可恢复。';
  if (!confirm(msg)) return;
  btn.disabled = true;
  try {
    await J4.submit(`/api/orders/${encodeURIComponent(orderId)}/cancel`, { method: 'POST', body: {} });
    J4.toast(paid ? '订单已取消，已原路退款' : '订单已取消', 'ok');
    loadOrders();
  } catch (e) {
    btn.disabled = false;
    if (e.status === 401) {
      clearBuyerSession();
      J4.toast('登录已失效，请重新登录', 'err');
      return;
    }
    J4.toast(e.message, 'err');
  }
}

/* 确认收货（R1）：仅开始发货状态由客户本人触发；不要求物流已签收 */
async function confirmReceipt(orderId, btn) {
  if (!confirm('确认已收到商品？确认后订单进入「交易完成」，不可再取消。')) return;
  btn.disabled = true;
  try {
    await J4.submit(`/api/orders/${encodeURIComponent(orderId)}/confirm-receipt`, { method: 'POST', body: {} });
    J4.toast('已确认收货，订单交易完成', 'ok');
    loadOrders();
  } catch (e) {
    btn.disabled = false;
    if (e.status === 401) {
      clearBuyerSession();
      J4.toast('登录已失效，请重新登录', 'err');
      return;
    }
    J4.toast(e.message, 'err');
  }
}

/* ---------- D5-2 订单收货地址（补填/修改；只写本订单快照） ---------- */
let editingAddressOrderId = null;

function openAddressModal(orderId) {
  const o = state.items.find((x) => String(x.orderId) === String(orderId));
  if (!o) return;
  editingAddressOrderId = orderId;
  const addr = o.shippingAddress || {};
  $('#addressTitle').textContent = addr.receiver ? '修改收货地址' : '填写收货地址';
  $('#addressFor').textContent = `订单 ${o.orderNo}：仅修改本笔订单的收货地址，不写入地址簿，也不修改默认地址。`;
  $('#addrReceiver').value = addr.receiver || '';
  $('#addrPhone').value = addr.phone || '';
  $('#addrProvince').value = addr.province || '';
  $('#addrCity').value = addr.city || '';
  $('#addrDetail').value = addr.detail || '';
  $('#addrError').textContent = '';
  $('#addressMask').classList.add('show');
  $('#addrReceiver').focus();
}

function closeAddressModal() {
  $('#addressMask').classList.remove('show');
  editingAddressOrderId = null;
}

function validateAddress(v) {
  if (!v.receiver) return '请填写收货人';
  if (v.receiver.length > 80) return '收货人不能超过 80 个字';
  if (!v.phone) return '请填写联系电话';
  if (!/^\d{11}$/.test(v.phone)) return '手机号必须是 11 位数字';
  if (v.province.length > 60) return '省份不能超过 60 个字';
  if (v.city.length > 60) return '城市不能超过 60 个字';
  if (!v.detail) return '请填写详细地址';
  if (v.detail.length > 240) return '详细地址不能超过 240 个字';
  return '';
}

async function saveAddress() {
  if (!editingAddressOrderId) return;
  const v = {
    receiver: $('#addrReceiver').value.trim(),
    phone: $('#addrPhone').value.trim(),
    province: $('#addrProvince').value.trim(),
    city: $('#addrCity').value.trim(),
    detail: $('#addrDetail').value.trim(),
  };
  const err = validateAddress(v);
  if (err) {
    $('#addrError').textContent = err;
    return;
  }
  const btn = $('#addrSave');
  btn.disabled = true;
  try {
    await J4.submit(`/api/orders/${encodeURIComponent(editingAddressOrderId)}/shipping-address`, {
      method: 'PUT',
      body: v,
    });
    J4.toast('收货地址已保存', 'ok');
    closeAddressModal();
    await loadOrders();
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      $('#addrError').textContent = '登录已失效，请重新登录';
      return;
    }
    $('#addrError').textContent = e.message;
  } finally {
    btn.disabled = false;
  }
}

/* ---------- 物流查询（FR-D14：未发货只显示待发货、不显示轨迹；签收后轨迹保留） ---------- */
function openShip() {
  $('#shipMask').classList.add('show');
}

function closeShip() {
  $('#shipMask').classList.remove('show');
}

function renderShip(d) {
  const body = $('#shipBody');
  const s = d && d.shipment;
  if (!s) {
    body.innerHTML = `<div class="empty">${J4.esc((d && d.error) || '暂无物流信息。')}</div>`;
    return;
  }
  if (!s.shipped) {
    body.innerHTML = `
      <div class="block-banner">
        <b>待发货。</b>商家尚未发货，暂无快递公司与物流轨迹。
      </div>
      <div class="hint">商家发货后会显示快递公司、运单号与四态轨迹；已签收后轨迹保留仍可查询。</div>`;
    return;
  }
  const st = J4Enum.shipmentStatus(s.status);
  const idx = st.index;
  const steps = J4Enum.shipment.order.map((k, i) => {
    const cls = i < idx ? 'done' : (i === idx ? 'active' : '');
    return `<div class="ship-step ${cls}"><span class="ship-dot"></span><span class="ship-label">${J4.esc(J4Enum.shipment.meta[k].label)}</span></div>`;
  }).join('<div class="ship-bar"></div>');
  const tracks = (s.traces || []).slice().reverse().map((t) => {
    const label = t.statusLabel || (J4Enum.shipmentStatus(t.status).label);
    return `
      <li class="ship-track-item">
        <span class="ship-track-time">${J4.fmtTime(t.changedAt)}</span>
        <span class="ship-track-text">${J4.esc(label)}${t.operator ? ' · ' + J4.esc(t.operator) : ''}</span>
      </li>`;
  }).join('');
  body.innerHTML = `
    <div class="as-item-head" style="margin-bottom:12px">
      <span class="order-no">${J4.esc(s.carrierLabel || J4Enum.carrierLabel(s.carrier))}</span>
      <span class="muted">运单号 ${J4.esc(s.trackingNo || '—')}</span>
      <span style="flex:1"></span>
      <span class="order-badge ${st.cls}">${J4.esc(s.statusLabel || st.label)}</span>
    </div>
    <div class="ship-steps">${steps}</div>
    ${tracks ? `<div class="divider"></div><ul class="ship-tracks">${tracks}</ul>`
             : '<div class="hint">暂无轨迹明细。</div>'}`;
}

async function showShipment(orderId) {
  openShip();
  $('#shipTitle').textContent = '物流信息';
  $('#shipBody').innerHTML = '<div class="empty">加载中…</div>';
  try {
    const d = await J4.load('/api/orders/' + encodeURIComponent(orderId) + '/shipment');
    renderShip(d);
  } catch (e) {
    $('#shipBody').innerHTML = `<div class="empty">${J4.esc(e.status === 403 ? '无权查看该订单的物流' : e.message)}</div>`;
  }
}

/* ---------- 事件 ---------- */
$('#ordersBody').addEventListener('click', (e) => {
  const cancelBtn = e.target.closest('[data-cancel]');
  if (cancelBtn) { cancelOrder(cancelBtn.dataset.cancel, cancelBtn); return; }
  const receiptBtn = e.target.closest('[data-receipt]');
  if (receiptBtn) { confirmReceipt(receiptBtn.dataset.receipt, receiptBtn); return; }
  const shipBtn = e.target.closest('[data-ship]');
  if (shipBtn) showShipment(shipBtn.dataset.ship);
  const addressBtn = e.target.closest('[data-address]');
  if (addressBtn) openAddressModal(addressBtn.dataset.address);
});
$$('#shipMask [data-close]').forEach((b) => b.addEventListener('click', closeShip));
$('#shipMask').addEventListener('click', (e) => { if (e.target.id === 'shipMask') closeShip(); });
$$('#addressMask [data-close]').forEach((b) => b.addEventListener('click', closeAddressModal));
$('#addressMask').addEventListener('click', (e) => { if (e.target.id === 'addressMask') closeAddressModal(); });
$('#addrSave').addEventListener('click', saveAddress);

loadOrders();
