/* 收货地址管理页逻辑（迭代 4 · J4-2 · 挑战需求 C · 对应后端 D4-3 AddressBook）
   口径（FR-D13，与 AddressBookService 一致）：
     - 多地址，最多 10 个（上限取接口返回的 max）
     - 第一个地址自动成为默认；默认唯一，可改不可直接删除
     - 删除默认地址前须先把其他地址设为默认；最后一个地址不能删除
     - 字段：收件人(≤20)、电话(11 位数字)、省(≤20)、市(≤20)、详细地址(≤100) 必填，标签(≤10) 选填
   接口（2026-12-15 已合入 develop · AddressBookController）：
     GET    /api/addresses               → {ok,total,max,items:[{id,receiver,phone,province,city,detail,tag,defaultAddress,fullText}]}
     POST   /api/addresses               {receiver,phone,province,city,detail,tag?,defaultAddress?} → {ok,address}
     PUT    /api/addresses/{id}          同上（不改归属；不传 defaultAddress 避免误改默认）
     DELETE /api/addresses/{id}          → {ok,id,total}；默认地址 / 最后一个被后端 400 拒绝
     POST   /api/addresses/{id}/default  → {ok,address} */

const $ = (s) => document.querySelector(s);

const MAX_ADDR = 10;

const state = {
  items: [],
  maxCount: MAX_ADDR,
  editingId: null,
};

/* ---------- 列表 ---------- */
function renderList() {
  const box = $('#addrList');
  if (!state.items.length) {
    box.innerHTML = '<div class="empty">还没有收货地址。<br>先添加一个，下单时就能直接选用。</div>';
  } else {
    box.innerHTML = state.items.map((a) => `
      <div class="addr-item${a.defaultAddress ? ' is-default' : ''}" data-id="${J4.esc(a.id)}">
        <div class="addr-head">
          <span class="addr-name">${J4.esc(a.receiver)}</span>
          <span class="addr-phone">${J4.esc(a.phone)}</span>
          ${a.defaultAddress ? '<span class="addr-tag">默认地址</span>' : ''}
          ${a.tag ? `<span class="addr-tag">${J4.esc(a.tag)}</span>` : ''}
        </div>
        <div class="addr-text">${J4.esc(a.province || '')} ${J4.esc(a.city || '')} ${J4.esc(a.detail || '')}</div>
        <div class="addr-ops">
          ${a.defaultAddress ? '' : `<button type="button" class="btn btn-ghost btn-sm" data-default="${J4.esc(a.id)}">设为默认</button>`}
          <button type="button" class="btn btn-outline btn-sm" data-edit="${J4.esc(a.id)}">编辑</button>
          <button type="button" class="btn btn-ghost btn-sm" data-del="${J4.esc(a.id)}"
                  ${a.defaultAddress ? 'disabled title="默认地址不可直接删除，请先将其他地址设为默认"' : ''}>删除</button>
        </div>
        ${a.defaultAddress ? '<div class="addr-lock">默认地址不可直接删除；如需删除，请先把其他地址设为默认。</div>' : ''}
      </div>`).join('');
  }

  const full = state.items.length >= state.maxCount;
  const addBtn = $('#addBtn');
  addBtn.disabled = full;
  addBtn.textContent = full ? `已达上限 ${state.maxCount} 个` : '新增收货地址';
  $('#addrHint').innerHTML = full
    ? `已达上限 ${state.maxCount} 个地址，需先删除一个才能新增。默认地址不能直接删除，删除前须先把其他地址设为默认。`
    : `最多保存 ${state.maxCount} 个地址（当前 ${state.items.length} 个）。默认地址不能直接删除，删除前须先把其他地址设为默认；最后一个地址不能删除。`;
}

async function loadAddresses() {
  try {
    const d = await J4.load('/api/addresses');
    state.items = (d && d.items) || [];
    state.maxCount = Number((d && d.max) || MAX_ADDR) || MAX_ADDR;
    renderList();
  } catch (e) {
    if (e.status === 401) {
      if (typeof clearBuyerSession === 'function') clearBuyerSession();
      $('#addrList').innerHTML = '登录已失效，请重新登录<br><a class="back-link" href="/login.html?next=%2Faddress.html">去登录</a>';
      return;
    }
    $('#addrList').innerHTML = `<div class="empty">${J4.esc(e.message)}</div>`;
  }
}

/* ---------- 表单 ---------- */
function openForm(addr) {
  state.editingId = addr ? addr.id : null;
  $('#formTitle').textContent = addr ? '编辑收货地址' : '新增收货地址';
  $('#fName').value = addr ? (addr.receiver || '') : '';
  $('#fPhone').value = addr ? (addr.phone || '') : '';
  $('#fProvince').value = addr ? (addr.province || '') : '';
  $('#fCity').value = addr ? (addr.city || '') : '';
  $('#fDetail').value = addr ? (addr.detail || '') : '';
  $('#fTag').value = addr ? (addr.tag || '') : '';
  $('#formError').textContent = '';
  $('#formCard').style.display = '';
  $('#fName').focus();
  $('#formCard').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}

function closeForm() {
  $('#formCard').style.display = 'none';
  state.editingId = null;
}

function readForm() {
  return {
    receiver: $('#fName').value.trim(),
    phone: $('#fPhone').value.trim(),
    province: $('#fProvince').value.trim(),
    city: $('#fCity').value.trim(),
    detail: $('#fDetail').value.trim(),
    tag: $('#fTag').value.trim(),
  };
}

/* 必填与格式校验：与 AddressBookService 同口径，先在前端拦一次，服务端仍是最终准 */
function validate(v) {
  if (!v.receiver) return '请填写收件人';
  if (v.receiver.length > 20) return '收货人不能超过 20 个字';
  if (!v.phone) return '请填写联系电话';
  if (!/^\d{11}$/.test(v.phone)) return '手机号必须是 11 位数字';
  if (!v.province) return '请填写省';
  if (v.province.length > 20) return '省/市不能超过 20 个字';
  if (!v.city) return '请填写市';
  if (v.city.length > 20) return '省/市不能超过 20 个字';
  if (!v.detail) return '请填写详细地址';
  if (v.detail.length > 100) return '详细地址不能超过 100 个字';
  if (v.tag.length > 10) return '标签不能超过 10 个字';
  return '';
}

async function save() {
  const v = readForm();
  const err = validate(v);
  if (err) {
    $('#formError').textContent = err;
    return;
  }
  const btn = $('#saveBtn');
  btn.disabled = true;
  try {
    if (state.editingId) {
      await J4.submit('/api/addresses/' + encodeURIComponent(state.editingId), { method: 'PUT', body: v });
      J4.toast('地址已更新', 'ok');
    } else {
      await J4.submit('/api/addresses', { method: 'POST', body: v });
      J4.toast('地址已保存', 'ok');
    }
    closeForm();
    await loadAddresses();
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      $('#formError').textContent = '登录已失效，请重新登录';
      return;
    }
    $('#formError').textContent = e.message;
  } finally {
    btn.disabled = false;
  }
}

/* ---------- 行内操作 ---------- */
async function setDefault(id) {
  try {
    await J4.submit('/api/addresses/' + encodeURIComponent(id) + '/default', { method: 'POST', body: {} });
    J4.toast('已设为默认地址', 'ok');
    await loadAddresses();
  } catch (e) {
    J4.toast(e.message, 'err');
  }
}

async function removeAddr(id) {
  const item = state.items.find((a) => String(a.id) === String(id));
  if (!item) return;
  /* 默认地址与最后一个地址直接拦在前端，后端同样会拒绝作为第二道保险 */
  if (item.defaultAddress) {
    J4.toast('默认地址不可直接删除，请先将其他地址设为默认', 'err');
    return;
  }
  if (state.items.length <= 1) {
    J4.toast('至少保留一个收货地址，最后一个不能删除', 'err');
    return;
  }
  if (!confirm('确认删除该收货地址？删除后不可恢复。')) return;
  try {
    await J4.submit('/api/addresses/' + encodeURIComponent(id), { method: 'DELETE' });
    J4.toast('地址已删除', 'ok');
    await loadAddresses();
  } catch (e) {
    J4.toast(e.message, 'err');
  }
}

/* ---------- 事件绑定 ---------- */
$('#addrList').addEventListener('click', (e) => {
  const setBtn = e.target.closest('[data-default]');
  const editBtn = e.target.closest('[data-edit]');
  const delBtn = e.target.closest('[data-del]');
  if (setBtn) setDefault(setBtn.dataset.default);
  if (editBtn) {
    const item = state.items.find((a) => String(a.id) === editBtn.dataset.edit);
    if (item) openForm(item);
  }
  if (delBtn && !delBtn.disabled) removeAddr(delBtn.dataset.del);
});

$('#addBtn').addEventListener('click', () => openForm(null));
$('#saveBtn').addEventListener('click', save);
$('#cancelBtn').addEventListener('click', closeForm);

async function init() {
  if (!J4.requireBuyer('/address.html')) return;
  await loadAddresses();
}

init();
