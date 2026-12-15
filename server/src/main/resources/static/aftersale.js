/* 售后申请与历史页逻辑（迭代 4 · J4-3 · 挑战需求 C）
   口径（FR-D16 / FR-A1，见《工作手册-迭代4》第二节）：
     - 只有「交易完成」状态的订单项可以发起售后
     - 标题必填、≤30 字；描述必填、≤200 字；图片选填、最多 3 张、单张 ≤2MB
     - 订单项编号只读带入；客户不选售后类型
     - 超过售后有效期（普通/银卡 14 天、金卡 30 天）前端拦截
   数据来源说明（2026-12-15 核对最新进度）：
     - 售后域（董嘉润 D4-2）尚未合入 develop：/api/aftersales/* 接口不存在，
       且已合入的 GET /api/orders/my 明细只返回 productId/productName/unitPrice/quantity，
       **不含订单项编号 orderItemId**，真实模式下无法带入只读订单项编号。
     - 因此本页在真实模式下明确提示「接口未就绪」并禁用申请；带 ?mock=1 时用
       mock-data.js 的演示数据（含 completedAt 与 orderItemId）走完整交互 ——
       不用演示数据冒充联调结果（手册红线）。
     - 售后三态与会员等级的枚举名走 enums.js，改名只改一处 */

const $ = (s) => document.querySelector(s);

const state = {
  member: { key: 'REGULAR', label: '普通客户', afterSaleDays: 14 },
  items: [],          /* [{order, item, deadline, daysLeft, expired}] */
  picked: null,
  images: [],
};

function statusBadge(status) {
  const m = J4Enum.afterSaleStatus(status);
  return `<span class="order-badge ${m.cls}">${J4.esc(m.label)}</span>`;
}

/* ---------- 会员与售后窗口 ---------- */
function renderMember() {
  const m = J4Enum.memberLevel(state.member.key);
  state.member = m;
  $('#memberLine').textContent = `会员：${m.label} · 售后期 ${m.afterSaleDays} 天`;
  $('#windowHint').innerHTML =
    `仅「交易完成」的订单项可以申请售后。${J4.esc(m.label)}的售后有效期是交易完成后 <b>${m.afterSaleDays}</b> 天，超期后申请按钮会被前端拦截。`;
}

/* 截止时间 = 交易完成时间（缺失时退化为下单时间）+ 会员等级天数 */
function deadlineOf(order) {
  const base = order.completedAt || order.createdAt;
  const d = new Date(base);
  if (Number.isNaN(d.getTime())) return null;
  d.setDate(d.getDate() + state.member.afterSaleDays);
  return d;
}

/* ---------- 可申请订单项 ---------- */
function renderItems() {
  const box = $('#itemList');
  if (!state.items.length) {
    box.innerHTML = '<div class="empty">暂无可申请售后的订单项。<br>只有交易完成的订单才能申请，<a class="back-link" href="/orders.html">去我的订单看看</a></div>';
    return;
  }
  box.innerHTML = state.items.map((row, idx) => {
    const o = row.order;
    const it = row.item;
    const dl = row.deadline ? J4.fmtTime(row.deadline) : '—';
    /* Order 目前没有 completedAt 字段（待 W4-1 / 董嘉润补），退化按下单时间估算，并在页面上标出来 */
    const est = o.completedAt ? '' : ' · 未返回交易完成时间，按下单时间估算';
    const tip = row.expired
      ? `<span class="as-expired">已超过售后有效期（截止 ${J4.esc(dl)}${J4.esc(est)}）</span>`
      : `<span class="as-left">剩余 ${row.daysLeft} 天（截止 ${J4.esc(dl)}${J4.esc(est)}）</span>`;
    return `
      <div class="as-item${row.expired ? ' is-expired' : ''}${state.picked === idx ? ' picked' : ''}" data-idx="${idx}">
        <div class="as-item-head">
          <span class="order-no">订单 ${J4.esc(o.orderNo)}</span>
          <span class="muted">订单项编号 ${J4.esc(it.orderItemId)}</span>
          <span style="flex:1"></span>
          ${tip}
        </div>
        <div class="as-item-body">
          <span class="as-item-name">${J4.esc(it.productName || ('商品 #' + it.productId))}</span>
          <span class="muted">${J4.esc(it.quantity)} 件 · ${J4.fmtMoney(it.unitPrice)}</span>
        </div>
        <div class="as-item-foot">
          ${row.expired
            ? '<button type="button" class="btn btn-ghost btn-sm" disabled>已超期，不可申请</button>'
            : `<button type="button" class="btn btn-outline btn-sm" data-pick="${idx}">申请售后</button>`}
        </div>
      </div>`;
  }).join('');
}

async function loadItems() {
  if (!J4.mockActive()) {
    state.member = J4Enum.memberLevel('REGULAR');
    renderMember();
    $('#windowHint').innerHTML += ' <b>（当前为默认普通客户口径）</b>';
    $('#itemList').innerHTML = `
      <div class="block-banner">
        <b>售后接口尚未就绪（董嘉润 D4-2 未合入 develop）。</b>
        售后申请与历史接口 /api/aftersales 尚未提供；同时订单列表接口暂未返回订单项编号（orderItemId），
        无法带入只读订单项编号。待 D4-2 合入后本页自动接上真实接口。<br>
        先用 <a href="/aftersale.html?mock=1">演示数据</a> 查看完整交互（按订单项发起、字数/图片/超期校验、历史三态）。
      </div>`;
    return;
  }
  try {
    const d = await J4.load('/api/orders/my?page=1');
    /* 会员等级只认后端返回的等级，再经 enums.js 取售后期天数 —— 前端不按消费金额算档 */
    if (d && d.memberLevel) state.member = J4Enum.memberLevel(d.memberLevel);
    renderMember();
    const orders = ((d && d.items) || []).filter((o) => o.status === 'COMPLETED');
    state.items = [];
    orders.forEach((o) => {
      (o.items || []).forEach((it) => {
        const deadline = deadlineOf(o);
        const base = o.completedAt || o.createdAt;
        const daysLeft = deadline ? state.member.afterSaleDays - J4.daysBetween(base) : 0;
        state.items.push({ order: o, item: it, deadline, daysLeft, expired: daysLeft < 0 });
      });
    });
    renderItems();
  } catch (e) {
    $('#itemList').innerHTML = `<div class="empty">${J4.esc(e.message)}</div>`;
  }
}

/* ---------- 申请表单 ---------- */
function pick(idx) {
  const row = state.items[idx];
  if (!row || row.expired) {
    J4.toast('该订单项已超过售后有效期', 'err');
    return;
  }
  state.picked = idx;
  renderItems();
  $('#fItemNo').value = row.item.orderItemId;
  $('#formCard').style.display = '';
  $('#fTitle').focus();
  $('#formCard').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}

function resetForm() {
  state.picked = null;
  state.images = [];
  $('#fItemNo').value = '';
  $('#fTitle').value = '';
  $('#fDesc').value = '';
  $('#fImages').value = '';
  $('#formError').textContent = '';
  renderImages();
  updateCounts();
  $('#formCard').style.display = 'none';
  renderItems();
}

function updateCounts() {
  $('#titleCount').textContent = $('#fTitle').value.length;
  $('#descCount').textContent = $('#fDesc').value.length;
}

function renderImages() {
  const box = $('#imgThumbs');
  box.innerHTML = state.images.map((img, i) => `
    <div class="img-thumb">
      <img src="${img.url}" alt="${J4.esc(img.name)}">
      <button type="button" class="img-del" data-del="${i}" title="移除">×</button>
    </div>`).join('');
}

/* 图片校验：张数与大小都拦在前端，上传接口未就绪（D4-2） */
function onPickImages(files) {
  const list = Array.from(files || []);
  for (const f of list) {
    if (state.images.length >= 3) {
      J4.toast('最多 3 张图片', 'err');
      break;
    }
    if (f.size > 2 * 1024 * 1024) {
      J4.toast(`「${f.name}」超过 2MB，已跳过`, 'err');
      continue;
    }
    if (!/^image\//.test(f.type)) {
      J4.toast(`「${f.name}」不是图片，已跳过`, 'err');
      continue;
    }
    state.images.push({ name: f.name, size: f.size, url: URL.createObjectURL(f) });
  }
  $('#fImages').value = '';
  renderImages();
}

function validate() {
  const title = $('#fTitle').value.trim();
  const desc = $('#fDesc').value.trim();
  if (!state.picked && state.picked !== 0) return '请先选择要申请售后的订单项';
  if (!title) return '请填写标题';
  if (title.length > 30) return '标题不超过 30 个字';
  if (!desc) return '请填写问题描述';
  if (desc.length > 200) return '问题描述不超过 200 个字';
  if (state.images.length > 3) return '图片最多 3 张';
  return '';
}

async function submit() {
  const err = validate();
  if (err) {
    $('#formError').textContent = err;
    return;
  }
  const row = state.items[state.picked];
  /* 二次拦截：选完到提交之间可能已经过点 */
  if (row.expired) {
    $('#formError').textContent = '该订单项已超过售后有效期，不能提交';
    return;
  }
  const btn = $('#submitBtn');
  btn.disabled = true;
  try {
    await J4.submit('/api/aftersales', {
      method: 'POST',
      body: {
        orderId: row.order.orderId,
        orderItemId: row.item.orderItemId,
        productName: row.item.productName,
        title: $('#fTitle').value.trim(),
        description: $('#fDesc').value.trim(),
        imageUrls: state.images.map((i) => i.name),
      },
    });
    J4.toast('售后申请已提交', 'ok');
    resetForm();
    switchTab('history');
    await loadHistory();
  } catch (e) {
    $('#formError').textContent = e.status === 404 ? '售后接口尚未就绪（董嘉润 D4-2 未合入）' : e.message;
  } finally {
    btn.disabled = false;
  }
}

/* ---------- 售后历史 ---------- */
async function loadHistory() {
  if (!J4.mockActive()) {
    $('#historyList').innerHTML = `
      <div class="block-banner">
        <b>售后历史接口尚未就绪（董嘉润 D4-2 未合入 develop）。</b>
        待 /api/aftersales/my 合入后，这里会显示每条售后的处理状态（待处理 / 已受理 / 已驳回）与处理结果。
      </div>`;
    return;
  }
  try {
    const d = await J4.load('/api/aftersales/my?page=1');
    if (d && d.memberLevel) {
      state.member = { key: d.memberLevel };
      renderMember();
    }
    const items = (d && d.items) || [];
    if (!items.length) {
      $('#historyList').innerHTML = '<div class="empty">还没有售后记录。<br>交易完成的订单可以在这里发起申请。</div>';
      return;
    }
    $('#historyList').innerHTML = items.map((a) => `
      <div class="as-history">
        <div class="as-item-head">
          <span class="order-no">${J4.esc(a.afterSaleNo || ('售后单 #' + a.afterSaleId))}</span>
          ${statusBadge(a.status)}
          <span style="flex:1"></span>
          <span class="order-time">${J4.fmtTime(a.createdAt)}</span>
        </div>
        <div class="as-history-title">${J4.esc(a.title)}</div>
        <div class="as-history-meta">订单项 ${J4.esc(a.orderItemId)} · ${J4.esc(a.productName || '')}</div>
        ${a.description ? `<div class="as-history-desc">${J4.esc(a.description)}</div>` : ''}
        ${a.result ? `<div class="as-history-result"><b>处理结果：</b>${J4.esc(a.result)}</div>` : '<div class="as-history-result muted">商家尚未给出处理结果。</div>'}
      </div>`).join('');
  } catch (e) {
    $('#historyList').innerHTML = `<div class="empty">${J4.esc(e.message)}</div>`;
  }
}

/* ---------- 标签页 ---------- */
function switchTab(name) {
  document.querySelectorAll('.tabs button').forEach((b) => {
    b.classList.toggle('active', b.dataset.tab === name);
  });
  $('#tab-apply').style.display = name === 'apply' ? '' : 'none';
  $('#tab-history').style.display = name === 'history' ? '' : 'none';
  if (name === 'apply') $('#formCard').style.display = state.picked === null ? 'none' : '';
}

/* ---------- 事件 ---------- */
document.querySelectorAll('.tabs button').forEach((b) => {
  b.addEventListener('click', () => switchTab(b.dataset.tab));
});
$('#itemList').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-pick]');
  if (btn) pick(Number(btn.dataset.pick));
});
$('#fTitle').addEventListener('input', updateCounts);
$('#fDesc').addEventListener('input', updateCounts);
$('#fImages').addEventListener('change', (e) => onPickImages(e.target.files));
$('#imgThumbs').addEventListener('click', (e) => {
  const b = e.target.closest('[data-del]');
  if (!b) return;
  state.images.splice(Number(b.dataset.del), 1);
  renderImages();
});
$('#submitBtn').addEventListener('click', submit);
$('#resetBtn').addEventListener('click', resetForm);

async function init() {
  if (!J4.requireBuyer('/aftersale.html')) return;
  state.member = J4.mockActive() ? J4Enum.memberLevel('GOLD') : J4Enum.memberLevel('REGULAR');
  renderMember();
  await loadItems();
  await loadHistory();
}

init();
