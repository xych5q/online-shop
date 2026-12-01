/* 我的订单页逻辑（J3-4 · 迭代 3 · 挑战需求 B）
   依赖接口（王振涛 W3-2 / W3-4，已就绪）：
     GET  /api/orders/my?page=n        → {ok,page,pageSize:10,total,items[{orderId,orderNo,status,totalAmount,createdAt,items[{productId,productName,unitPrice,quantity}]}]}
     POST /api/orders/{id}/cancel      → {ok,orderId,status}（仅前三态，不填原因 G2）
   状态取值（2026-11-18 组会裁决，序列化为大写枚举名；W3-1 状态机 v3）：
     PLACED 客户下单 / CONFIRMED 商家确认 / PREPARED 备货完成
     SHIPPING 开始发货 / COMPLETED 交易完成 / CANCELLED 已取消
   口径：
     - 每页 10 条、按下单时间倒序（P5）；已取消保留并置灰（G4）；无「失败」值（B.1.1-9）
     - 买家取消窗口 = 前三态（B.1.2-2）；按钮显隐由前端按状态控制，
       服务端复检为第二道保险（窗口规则找王振涛 W3-4 对齐） */
const $ = (s) => document.querySelector(s);

const state = { page: 1, total: 0, items: [] };

/* 买家可取消窗口：前三个状态（B.1.2-2） */
const BUYER_CANCELLABLE = ['PLACED', 'CONFIRMED', 'PREPARED'];

const STATUS_META = {
  PLACED:    { label: '客户下单', cls: 'st-placed' },
  CONFIRMED: { label: '商家确认', cls: 'st-confirmed' },
  PREPARED:  { label: '备货完成', cls: 'st-prepared' },
  SHIPPING:  { label: '开始发货', cls: 'st-shipping' },
  COMPLETED: { label: '交易完成', cls: 'st-completed' },
  CANCELLED: { label: '已取消',   cls: 'st-cancelled' },
};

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

function fmtTime(v) {
  if (!v) return '—';
  const d = new Date(v);
  if (isNaN(d.getTime())) return esc(v);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

function fmtPrice(v) {
  return Number(v).toFixed(2);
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
    throw err;
  }
  return data;
}

function statusBadge(status) {
  const meta = STATUS_META[status] || { label: status, cls: 'st-placed' };
  return `<span class="order-badge ${meta.cls}">${esc(meta.label)}</span>`;
}

function renderOrder(o) {
  const cancelled = o.status === 'CANCELLED';
  const canCancel = BUYER_CANCELLABLE.includes(o.status);
  return `
    <div class="order-card${cancelled ? ' order-cancelled' : ''}" data-id="${esc(o.orderId)}">
      <div class="order-head">
        <span class="order-no">订单号 ${esc(o.orderNo)}</span>
        ${statusBadge(o.status)}
        <span class="order-time">${fmtTime(o.createdAt)}</span>
        <span style="flex:1"></span>
        <span class="order-amount">￥${fmtPrice(o.totalAmount)}</span>
      </div>
      <div class="order-items">
        ${(o.items || []).map((it) => `
          <div class="order-line">
            <a href="/product.html?id=${esc(it.productId)}" class="cart-name">${esc(it.productName || ('商品 #' + it.productId))}</a>
            <span class="muted">× ${esc(it.quantity)}　单价 ￥${fmtPrice(it.unitPrice)}</span>
          </div>`).join('')}
      </div>
      <div class="order-foot">
        <span class="muted">${cancelled ? '该订单已取消，商品已回补库存' : (canCancel ? '开始发货后不可取消' : '订单进行中')}</span>
        <span style="flex:1"></span>
        ${canCancel ? `<button type="button" class="btn btn-outline btn-sm" data-cancel="${esc(o.orderId)}">取消订单</button>` : ''}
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
  const totalPages = Math.max(Math.ceil(state.total / 10), 1);
  body.innerHTML = state.items.map(renderOrder).join('');
  pager.innerHTML = `
    <span>共 ${state.total} 单 · 第 ${state.page} / ${totalPages} 页</span>
    <button class="btn btn-ghost btn-sm" id="prevPage" ${state.page <= 1 ? 'disabled' : ''}>上一页</button>
    <button class="btn btn-ghost btn-sm" id="nextPage" ${state.page >= totalPages ? 'disabled' : ''}>下一页</button>
  `;
  $('#prevPage').addEventListener('click', () => { state.page--; loadOrders(); });
  $('#nextPage').addEventListener('click', () => { state.page++; loadOrders(); });
}

async function loadOrders() {
  if (!buyerToken()) {
    $('#ordersBody').innerHTML = '未登录或登录已失效<br><a class="back-link" href="/login.html?next=%2Forders.html">去登录</a>';
    $('#pager').innerHTML = '';
    return;
  }
  try {
    const data = await api('/api/orders/my?page=' + state.page);
    state.page = data.page || state.page;
    state.total = data.total || 0;
    state.items = data.items || [];
    renderPage();
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      $('#ordersBody').innerHTML = '登录已失效，请重新登录<br><a class="back-link" href="/login.html?next=%2Forders.html">去登录</a>';
      $('#pager').innerHTML = '';
      return;
    }
    $('#ordersBody').innerHTML = `<div class="empty">${esc(e.message)}</div>`;
  }
}

/* 买家取消（C1）：仅前三态；不填原因（G2）；服务端窗口复检为第二道保险 */
async function cancelOrder(orderId, btn) {
  if (!confirm('确认取消该订单？取消后整单作废、商品回补库存，此操作不可恢复。')) return;
  btn.disabled = true;
  try {
    await api(`/api/orders/${encodeURIComponent(orderId)}/cancel`, { method: 'POST', body: {} });
    toast('订单已取消', 'ok');
    loadOrders();
  } catch (e) {
    btn.disabled = false;
    if (e.status === 401) {
      clearBuyerSession();
      toast('登录已失效，请重新登录', 'err');
      return;
    }
    toast(e.message, 'err');
  }
}

$('#ordersBody').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-cancel]');
  if (btn) cancelOrder(btn.dataset.cancel, btn);
});

loadOrders();
