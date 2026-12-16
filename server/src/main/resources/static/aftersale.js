/* 售后申请与历史页逻辑（迭代 4 · J4-3 · 挑战需求 C）
   口径（FR-D16 / FR-A1，见《工作手册-迭代4》第二节）：
     - 只有「交易完成」状态的订单项可以发起售后
     - 标题必填、≤30 字；描述必填、≤200 字；图片选填、最多 3 张、单张 ≤2MB
     - 订单项编号只读带入；客户不选售后类型
     - 超过售后有效期（普通/银卡 14 天、金卡 30 天）前端拦截
   数据来源说明（2026-12-16 D4-2 后端联调）：
     - 真实模式读取 GET /api/orders/my（含 memberLevel / completedAt / orderItemId）
       与 /api/aftersales/my，提交 POST /api/aftersales；带 ?mock=1 时仍走
       mock-data.js 的演示数据（J4.load 内部切换），不用演示数据冒充联调结果。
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
  const key = String(m.key || 'REGULAR').toLowerCase();
  $('#memberLine').innerHTML = `<span class="mem-badge mem-${J4.esc(key)}">${J4.esc(m.label)}</span> <span class="mem-item">售后无忧期 <b>${m.afterSaleDays} 天</b></span>`;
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
    /* 兼容未返回交易完成时间的旧数据：退化按下单时间估算，并在页面上标出来 */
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

/* 图片校验：张数、大小、类型都拦在前端；类型与后端 AfterSaleImage 一致（仅 JPG/PNG），
   当前接口契约只提交文件名，真实文件上传另行迭代 */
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
    if (!/\.(jpe?g|png)$/i.test(f.name) || (f.type && !/^image\/(jpeg|jpg|png)$/i.test(f.type))) {
      J4.toast(`「${f.name}」仅支持 JPG / PNG 图片，已跳过`, 'err');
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
    $('#formError').textContent = e.message;
  } finally {
    btn.disabled = false;
  }
}

/* ---------- 售后历史 ---------- */
async function loadHistory() {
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
    $('#historyList').innerHTML = items.map((a) => {
      const meta = J4Enum.afterSaleStatus(a.status);
      const canWithdraw = a.status === 'PENDING' && !a.accepted;
      const resultHtml = a.result
        ? `<div class="as-history-result">${a.status === 'REJECTED'
            ? '<b>驳回原因：</b>'
            : `<b>处理结果${a.resultTypeLabel ? '（' + J4.esc(a.resultTypeLabel) + '）' : ''}：</b>`}${J4.esc(a.result)}</div>`
        : '<div class="as-history-result muted">商家尚未给出处理结果。</div>';
      const imgs = Array.isArray(a.imageUrls) && a.imageUrls.length
        ? `<div class="as-history-meta">凭证：${a.imageUrls.map((u) => J4.esc(String(u).startsWith('data:') ? '图片凭证' : u)).join('、')}</div>`
        : '';
      return `
      <div class="as-history">
        <div class="as-item-head">
          <span class="order-no">${J4.esc(a.afterSaleNo || ('售后单 #' + a.afterSaleId))}</span>
          <span class="order-badge ${meta.cls}">${J4.esc(a.statusLabel || meta.label)}</span>
          ${a.accepted ? `<span class="muted">商家已受理${a.acceptedAt ? ' · ' + J4.fmtTime(a.acceptedAt) : ''}</span>` : ''}
          <span style="flex:1"></span>
          <span class="order-time">${J4.fmtTime(a.createdAt)}</span>
        </div>
        <div class="as-history-title">${J4.esc(a.title)}</div>
        <div class="as-history-meta">订单项 ${J4.esc(a.orderItemId)} · ${J4.esc(a.productName || '')}</div>
        ${a.description ? `<div class="as-history-desc">${J4.esc(a.description)}</div>` : ''}
        ${imgs}
        ${resultHtml}
        ${(canWithdraw || a.accepted) ? `
        <div class="as-item-foot" style="justify-content:space-between;align-items:center;margin-top:8px">
          <span class="muted" style="font-size:12px">${canWithdraw ? '待处理且商家尚未受理，可撤回后重新申请（撤回将删除本条申请）' : '商家已受理，不可撤回'}</span>
          ${canWithdraw ? `<button type="button" class="btn btn-ghost btn-sm" data-withdraw="${J4.esc(a.afterSaleId)}">撤回申请</button>` : ''}
        </div>` : ''}
      </div>`;
    }).join('');
  } catch (e) {
    $('#historyList').innerHTML = `<div class="empty">${J4.esc(e.message)}</div>`;
  }
}

/* 撤回申请（C.3.2-4）：仅待处理且商家尚未受理；撤回后删除申请记录，可重新提交 */
async function withdrawAfterSale(afterSaleId, btn) {
  if (!confirm('确认撤回该售后申请？撤回后本条申请将被删除，可重新提交。')) return;
  btn.disabled = true;
  try {
    await J4.submit(`/api/aftersales/${encodeURIComponent(afterSaleId)}/withdraw`, { method: 'POST', body: {} });
    J4.toast('售后申请已撤回', 'ok');
    await loadHistory();
    await loadItems();
  } catch (e) {
    btn.disabled = false;
    J4.toast(e.message, 'err');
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
$('#historyList').addEventListener('click', (e) => {
  const b = e.target.closest('[data-withdraw]');
  if (b) withdrawAfterSale(b.dataset.withdraw, b);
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
