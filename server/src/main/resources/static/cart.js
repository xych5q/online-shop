/* 我的购物车页逻辑（J3-2 · 迭代 3 · 挑战需求 B）
   依赖接口（董嘉润 D3-2，已就绪）：
     GET    /api/cart                        → {ok,total,items[{productId,name,unitPrice,quantity,subtotal,status,offShelfReason,available,stockSufficient,addedAt}]}
     POST   /api/cart/{productId}/quantity   {quantity}   覆盖式调整，必须 > 0
     DELETE /api/cart/{productId}            逐件移除（幂等）
     POST   /api/cart/to-favorites           {productIds:[..]} → {ok,moved[],alreadyFavorited[],notInCart[]}
   口径（FR-D10 / G10-G15）：
     - 条目只列名称、单价、数量、小计；不显示缩略图与总计金额（G12）
     - 售罄 / 已下架商品保留、置灰并标注、不能结算（G11）
     - 可用性统一以后端 available 为准，不用 status 自行推导
     - 无一键清空，只能逐件移除（SRS 1.2）
     - 勾选多条一次转收藏，转后移出购物车；已在收藏中静默去重（FR-D11/G14/G15） */
const $ = (s) => document.querySelector(s);

let items = [];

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

/* 兼容 ISO 字符串与 [y,m,d,h,mi,s] 数组两种序列化结果 */
function fmtTime(v) {
  if (!v) return '—';
  const d = Array.isArray(v) ? new Date(v[0], v[1] - 1, v[2], v[3] || 0, v[4] || 0, v[5] || 0) : new Date(v);
  if (isNaN(d.getTime())) return '—';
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

/* 不可购买标注（与 favorites.js 同一套口径，兼容迭代 2 遗留状态值） */
function unavailableLabel(it) {
  const status = String(it.status || '').toUpperCase();
  const reason = String(it.offShelfReason || '').toUpperCase();
  if (status === 'SOLD_OUT' || (status === 'OFF_SHELF' && reason === 'SOLD_OUT')) return '已售罄';
  if (status === 'FROZEN') return '已下架';
  if (status === 'OFF_SHELF') return '已下架';
  return it.available ? null : '已下架';
}

function checkedIds() {
  return items
    .filter((it) => it.available && $('#ck-' + it.productId) && $('#ck-' + it.productId).checked)
    .map((it) => it.productId);
}

function renderRow(it) {
  const label = unavailableLabel(it);
  const locked = !it.available;
  const lowStock = it.available && !it.stockSufficient;
  return `
    <tr class="cart-row${locked ? ' row-locked' : ''}" data-id="${esc(it.productId)}">
      <td class="col-ck">
        <input type="checkbox" class="cart-ck" id="ck-${esc(it.productId)}"
               data-id="${esc(it.productId)}" ${locked ? 'disabled' : ''}>
      </td>
      <td class="col-name">
        <a href="/product.html?id=${esc(it.productId)}" class="cart-name">${esc(it.name)}</a>
        ${label ? `<span class="badge ${label === '已售罄' ? 'soldout' : 'off'}">${label}</span>` : ''}
        ${lowStock ? '<span class="badge lowstock">库存不足</span>' : ''}
        <div class="muted" style="font-size:11px">加入于 ${fmtTime(it.addedAt)}</div>
      </td>
      <td class="col-price">￥${fmtPrice(it.unitPrice)}</td>
      <td class="col-qty">
        <span class="qty-stepper">
          <button type="button" class="qty-btn" data-step="-1" data-id="${esc(it.productId)}" ${locked ? 'disabled' : ''}>−</button>
          <span class="qty-val" id="qty-${esc(it.productId)}">${esc(it.quantity)}</span>
          <button type="button" class="qty-btn" data-step="1" data-id="${esc(it.productId)}" ${locked ? 'disabled' : ''}>＋</button>
        </span>
      </td>
      <td class="col-subtotal">￥<span id="sub-${esc(it.productId)}">${fmtPrice(it.subtotal)}</span></td>
      <td class="col-op">
        <button type="button" class="link-btn" data-remove="${esc(it.productId)}">移除</button>
      </td>
    </tr>
  `;
}

function renderList() {
  const body = $('#cartBody');
  const ops = $('#cartOps');
  if (!items.length) {
    body.innerHTML = '<div class="empty">购物车是空的<br><a class="back-link" href="/">去首页挑选商品</a></div>';
    ops.style.display = 'none';
    return;
  }
  body.innerHTML = `
    <table class="table cart-table">
      <thead><tr><th></th><th>商品</th><th>单价</th><th>数量</th><th>小计</th><th></th></tr></thead>
      <tbody>${items.map(renderRow).join('')}</tbody>
    </table>
  `;
  ops.style.display = '';
  renderOps();
}

/* 底部操作条：勾选计数 + 批量转收藏 + 去结算（G12：购物车不显示总计金额）
   仅当已勾选商品未满免运费门槛时，提示本单运费与还差多少免运费（不展示商品合计） */
function renderOps() {
  const ops = $('#cartOps');
  const ids = checkedIds();
  const cfg = (typeof J4Enum !== 'undefined' && J4Enum.pricing)
    ? J4Enum.pricing : { freeShippingThreshold: 100, shippingFee: 8 };
  const picked = items.filter((it) => ids.includes(it.productId));
  const goodsTotal = picked.reduce((sum, it) => sum + Number(it.unitPrice) * Number(it.quantity), 0);
  let shipTip = '';
  if (ids.length) {
    if (goodsTotal < cfg.freeShippingThreshold) {
      const diff = cfg.freeShippingThreshold - goodsTotal;
      shipTip = `<div class="ship-tip warn">已选商品未满 ￥${cfg.freeShippingThreshold}，本单将收运费 ￥${Number(cfg.shippingFee).toFixed(2)}；再选 ￥${diff.toFixed(2)} 即可免运费。</div>`;
    } else {
      shipTip = `<div class="ship-tip ok">已选商品满 ￥${cfg.freeShippingThreshold}，本单免运费。</div>`;
    }
  }
  ops.innerHTML = `
    <div class="cart-ops">
      <label class="cart-all"><input type="checkbox" id="ckAll"> 全选可结算商品</label>
      <span class="muted">已勾选 ${ids.length} 件</span>
      <span style="flex:1"></span>
      <button type="button" class="btn btn-outline" id="toFavBtn" ${ids.length ? '' : 'disabled'}>转收藏</button>
      <button type="button" class="btn btn-primary" id="checkoutBtn" ${ids.length ? '' : 'disabled'}>去结算</button>
    </div>
    ${shipTip}
  `;
  const all = $('#ckAll');
  const selectable = items.filter((it) => it.available);
  if (all) {
    all.checked = selectable.length > 0 && selectable.every((it) => $('#ck-' + it.productId).checked);
    all.addEventListener('change', () => {
      selectable.forEach((it) => { $('#ck-' + it.productId).checked = all.checked; });
      renderOps();
    });
  }
  items.forEach((it) => {
    if (!it.available) return;
    const ck = $('#ck-' + it.productId);
    if (ck) ck.onchange = renderOps;
  });
  const favBtn = $('#toFavBtn');
  if (favBtn) favBtn.addEventListener('click', toFavorites);
  const goBtn = $('#checkoutBtn');
  if (goBtn) goBtn.addEventListener('click', goCheckout);
}

async function loadCart() {
  if (!buyerToken()) {
    $('#cartBody').innerHTML = '未登录或登录已失效<br><a class="back-link" href="/login.html?next=%2Fcart.html">去登录</a>';
    $('#cartOps').style.display = 'none';
    return;
  }
  try {
    const data = await api('/api/cart');
    items = (data.items || []).slice();
    renderList();
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      $('#cartBody').innerHTML = '登录已失效，请重新登录<br><a class="back-link" href="/login.html?next=%2Fcart.html">去登录</a>';
      $('#cartOps').style.display = 'none';
      return;
    }
    $('#cartBody').innerHTML = `<div class="empty">${esc(e.message)}</div>`;
  }
}

/* 数量调整：±1 后覆盖式提交；先改本地再发请求，失败回滚重绘 */
async function changeQuantity(productId, step) {
  const it = items.find((x) => String(x.productId) === String(productId));
  if (!it) return;
  const next = it.quantity + step;
  if (next < 1) return; /* 移除请走「移除」，数量不降到 0 */
  try {
    await api(`/api/cart/${encodeURIComponent(productId)}/quantity`, { method: 'POST', body: { quantity: next } });
    it.quantity = next;
    it.subtotal = Number(it.unitPrice) * next;
    $('#qty-' + it.productId).textContent = next;
    $('#sub-' + it.productId).textContent = fmtPrice(it.subtotal);
    renderOps();   /* 数量变化后同步「满 ￥100 免运费」提示 */
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      toast('登录已失效，请重新登录', 'err');
      return;
    }
    toast(e.message, 'err');
  }
}

/* 逐件移除（DELETE 幂等）：成功后就地移除行 */
async function removeItem(productId) {
  try {
    await api('/api/cart/' + encodeURIComponent(productId), { method: 'DELETE' });
    items = items.filter((it) => String(it.productId) !== String(productId));
    renderList();
    toast('已移除', 'ok');
  } catch (e) {
    if (e.status === 401) {
      clearBuyerSession();
      toast('登录已失效，请重新登录', 'err');
      return;
    }
    toast(e.message, 'err');
  }
}

/* 批量转收藏（FR-D11）：转后移出购物车；已在收藏中静默去重（G15），按返回分类提示 */
async function toFavorites() {
  const ids = checkedIds();
  if (!ids.length) return;
  const btn = $('#toFavBtn');
  btn.disabled = true;
  try {
    const data = await api('/api/cart/to-favorites', { method: 'POST', body: { productIds: ids } });
    const moved = (data.moved || []).length;
    const dup = (data.alreadyFavorited || []).length;
    const gone = (data.notInCart || []).length;
    toast(`已转收藏 ${moved} 件${dup ? `，其中 ${dup} 件原本已在收藏中` : ''}${gone ? `；${gone} 件已不在购物车` : ''}`, 'ok');
    loadCart();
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

/* 去结算：把勾选条目交给结算页（sessionStorage 传递，J3-3）；
   售罄 / 库存不足在这里不拦截——整单校验统一发生在结算提交时（B.2.2-6 / G11） */
function goCheckout() {
  const ids = checkedIds();
  if (!ids.length) {
    toast('请先勾选要结算的商品', 'err');
    return;
  }
  const lines = items
    .filter((it) => ids.includes(it.productId))
    .map((it) => ({ productId: it.productId, quantity: it.quantity }));
  sessionStorage.setItem('checkout_items', JSON.stringify(lines));
  location.href = '/checkout.html';
}

/* 事件委托：数量步进 / 移除 / 勾选 */
$('#cartBody').addEventListener('click', (e) => {
  const step = e.target.closest('.qty-btn');
  if (step) {
    changeQuantity(step.dataset.id, Number(step.dataset.step));
    return;
  }
  const rm = e.target.closest('[data-remove]');
  if (rm) removeItem(rm.dataset.remove);
});

loadCart();
