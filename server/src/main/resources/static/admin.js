/* 卖家后台逻辑 */
const $ = (s) => document.querySelector(s);

function toast(msg, type) {
  const t = $('#toast');
  t.textContent = msg;
  t.className = 'toast show ' + (type || '');
  clearTimeout(t._timer);
  t._timer = setTimeout(() => (t.className = 'toast'), 2600);
}

function fmtTime(iso) {
  if (!iso) return '-';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '-';
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

function fmtPrice(v) {
  return Number(v).toFixed(2);
}

function esc(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[c]));
}

let token = localStorage.getItem('seller_token') || '';

async function api(path, opts) {
  const res = await fetch(path, {
    headers: { 'Content-Type': 'application/json', 'X-Token': token },
    ...opts,
    body: opts && opts.body ? JSON.stringify(opts.body) : undefined,
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw Object.assign(new Error(data.error || '请求失败'), { status: res.status });
  return data;
}

/* ---------- 登录 ---------- */
async function login() {
  const username = $('#loginUser').value.trim();
  const password = $('#loginPass').value;
  $('#loginError').textContent = '';
  if (!username || !password) {
    $('#loginError').textContent = '请输入用户名与密码';
    return;
  }
  try {
    const data = await api('/api/seller/login', { method: 'POST', body: { username, password } });
    token = data.token;
    localStorage.setItem('seller_token', token);
    enterAdmin();
  } catch (e) {
    $('#loginError').textContent = e.message;
  }
}

async function enterAdmin() {
  $('#loginCard').style.display = 'none';
  $('#adminBody').style.display = '';
  // 发布表单、改挂类别下拉都依赖类别树，先备好再渲染工作台
  await loadCategories();
  loadProducts(true);
}

function showLogin() {
  $('#loginCard').style.display = '';
  $('#adminBody').style.display = 'none';
}

/* ---------- 类别树（后台共用：发布表单 / 改挂类别 / 类别管理） ---------- */
let categoryTree = [];
let categoryLoaded = false;

/** 拉取两级类别树（GET /api/categories/tree，买家侧同一接口，无需鉴权） */
async function loadCategories(force) {
  if (categoryLoaded && !force) return categoryTree;
  try {
    const data = await api('/api/categories/tree');
    categoryTree = data.categories || [];
    categoryLoaded = true;
  } catch (e) {
    categoryTree = [];
    toast(e.message, 'err');
  }
  return categoryTree;
}

/** 二级类别下拉项（按一级分组），value 为二级类别 id */
function leafOptionsHtml(selectedId, placeholder) {
  const groups = categoryTree
    .map((c) => {
      const kids = c.children || [];
      if (!kids.length) return '';
      const opts = kids
        .map((k) => `<option value="${k.id}"${String(k.id) === String(selectedId) ? ' selected' : ''}>${esc(k.name)}</option>`)
        .join('');
      return `<optgroup label="${esc(c.name)}">${opts}</optgroup>`;
    })
    .join('');
  return `<option value="">${esc(placeholder || '请选择二级类别')}</option>${groups}`;
}

/** 商品已挂类别的可读名称：一级 / 二级 */
function categoryLabel(categoryId) {
  for (const c of categoryTree) {
    for (const k of (c.children || [])) {
      if (String(k.id) === String(categoryId)) return `${c.name} / ${k.name}`;
    }
  }
  return categoryId ? `未知类别（id=${categoryId}）` : '未设置';
}

/** 是否存在可用二级类别（发布商品必须有） */
function hasLeafCategory() {
  return categoryTree.some((c) => (c.children || []).length > 0);
}

/* ---------- 当前商品：商品列表 + 详情 ---------- */
/**
 * 数据来源（接口见 docs/design/接口设计-卖家后台管理.md）：
 *   列表 GET /api/seller/products?status=all&page=1&size=10
 *        → { ok, page, totalPages, total, items:[{id,name,status,stock,price,pendingCount,
 *            inTransaction,frozenBy,imageUrl,description,categoryId,createdAt}] }
 *   详情 = 列表项（名称 / 价格 / 库存 / 状态 / 冻结类型 / 主图 / 描述 / 类别）+ 该商品全部意向 GET .../{id}/intents
 *        图集另外解析：列表项带 images / imageUrls 就直接用；只带主图时，对在售 / 冻结商品
 *        补一次公开详情 GET /api/products/{id}（只有它返回 images）——售罄 / 已下架必然 404，
 *        退化为单张主图，见 resolveProductImages()。
 *   待处理失败意向 = 该商品 intents 中 status=failed 且 disposed 不为 true 的（不依赖 overview）。
 */
let productList = { page: 1, size: 10, status: 'all', items: [], total: 0, totalPages: 1 };
let selectedProductId = null;
let selectedDetail = null;
let publishOpen = false;
let lastListJson = '';
// 详情数据的快照：轮询每 5 秒 loadDetail 一次，数据没变就不重绘，
// 否则买家缩略图选中态会被打回第一张、图片也会闪一下
let lastDetailJson = null;

/**
 * 详情图集（发表单支持 9 张，后台要能看到 9 张，否则等于只有主图）。
 * 优先用列表项里下发的 images / imageUrls；老版本列表接口只给主图 imageUrl，
 * 此时对买家可见的商品（在售 / 冻结）补一次公开详情 GET /api/products/{id} 拿 images，
 * 售罄 / 已下架的公开详情必然 404，退化为只显示主图。
 * 结果按商品 id 缓存：图片发布后不可改，避免 5 秒轮询反复请求。
 */
const imageCache = new Map();
async function resolveProductImages(row) {
  const own = Array.isArray(row.images) ? row.images
    : Array.isArray(row.imageUrls) ? row.imageUrls : null;
  if (own && own.length) return own.slice();
  if (imageCache.has(row.id)) return imageCache.get(row.id);
  let list = row.imageUrl ? [row.imageUrl] : [];
  if (row.status === 'on_sale') {
    try {
      const d = await api(`/api/products/${row.id}`);
      const imgs = d && d.product && d.product.images;
      if (Array.isArray(imgs) && imgs.length) list = imgs.slice();
    } catch (e) {
      // 拿不到图集不影响详情其余部分，保留主图
    }
  }
  imageCache.set(row.id, list);
  return list;
}

/** 上一次点开的缩略图下标：轮询重绘后接着显示同一张，不被打回第一张 */
const picIndexById = new Map();

/* 列表请求序号：5 秒轮询与手动翻页 / 切筛选可能并发，只认最后一次 */
let listSeq = 0;

const STATUS_FILTERS = [
  ['all', '全部'],
  ['on_sale', '在售'],
  ['sold_out', '已售罄'],
  ['off_shelf', '已下架'],
];
/* 迭代 3 两态口径（L3-1）：后端 parseStatus 只认 all / on_sale / off_shelf。
   「已售罄」是前端虚拟筛选（sold_out）：后端没有独立售罄状态，
   售罄 = off_shelf + offShelfReason=SOLD_OUT，拉全「已下架」数据后在本地过滤分页，
   请求仍全部使用后端合法取值；「冻结 / 交易中」筛选已随冻结能力废止删除（原样保留会 400）。 */

/**
 * 商品状态徽标（status 为小写下划线，两态口径）。
 * 已下架按 offShelfReason 区分：SOLD_OUT = 售罄自动下架（可补货恢复），MANUAL = 卖家手动下架。
 * 迭代 2 的冻结态（status=frozen + frozenBy）已随冻结能力废止，不再出现。
 */
function productBadge(p) {
  if (p.status === 'on_sale') return '<span class="badge on">在售</span>';
  if (p.status === 'off_shelf' && p.offShelfReason === 'SOLD_OUT') return '<span class="badge off">已售罄</span>';
  return '<span class="badge off">已下架</span>';
}

/* ---------- 商品列表 ---------- */
async function loadProducts(force) {
  const seq = ++listSeq;
  try {
    if (productList.status === 'sold_out') {
      /* 前端虚拟筛选「已售罄」：后端无此筛选值，拉全「已下架」各页，
         本地筛出 offShelfReason=SOLD_OUT 再按每页 size 条本地分页 */
      const all = [];
      let totalPages = 1;
      for (let p = 1; p <= totalPages; p++) {
        const data = await api(`/api/seller/products?status=off_shelf&page=${p}&size=${productList.size}`);
        if (seq !== listSeq) return;    // 期间切换了筛选 / 翻页，本次结果作废
        totalPages = data.totalPages || 1;
        all.push(...(data.items || []));
      }
      const soldOut = all.filter((p) => p.offShelfReason === 'SOLD_OUT');
      productList.total = soldOut.length;
      productList.totalPages = Math.max(1, Math.ceil(soldOut.length / productList.size));
      productList.page = Math.min(Math.max(1, productList.page), productList.totalPages);
      productList.items = soldOut.slice((productList.page - 1) * productList.size, productList.page * productList.size);
    } else {
      const data = await api(`/api/seller/products?status=${productList.status}&page=${productList.page}&size=${productList.size}`);
      if (seq !== listSeq) return;    // 期间又发出了新请求，本次结果作废
      productList.page = data.page || 1;
      productList.totalPages = data.totalPages || 1;
      productList.total = data.total || 0;
      productList.items = data.items || [];

      // 页码越界（筛选后总数变少 / 本页商品被下架）→ 回到最后一页，不停在空页
      if (productList.totalPages >= 1 && productList.page > productList.totalPages) {
        productList.page = productList.totalPages;
        lastListJson = '';
        return loadProducts(force);
      }
    }

    // 选中项不在本页了（被筛掉 / 页码越界 / 刚下架）→ 退回第一件
    if (!productList.items.some((p) => p.id === selectedProductId)) {
      selectedProductId = productList.items.length ? productList.items[0].id : null;
    }

    const json = JSON.stringify(productList.items) + '|' + selectedProductId + '|' + productList.page + '|' + productList.status;
    if (json !== lastListJson || force) {
      lastListJson = json;
      renderProductList();
    }
    await loadDetail();
  } catch (e) {
    if (e.status === 401) {
      token = '';
      localStorage.removeItem('seller_token');
      showLogin();
    } else {
      toast(e.message, 'err');
    }
  }
}

function renderProductList() {
  const card = $('#productListCard');
  if (!card) return;
  const items = productList.items;

  const rows = items.map((p) => `
    <div class="pl-row${p.id === selectedProductId ? ' active' : ''}" data-pid="${p.id}">
      <div class="pl-main">
        <div class="pl-name">${esc(p.name)}</div>
        <div class="pl-meta">库存 ${p.stock == null ? 0 : p.stock} 件 · 排队 ${p.pendingCount || 0} 人 · 发布于 ${fmtTime(p.createdAt)}</div>
      </div>
      <div class="pl-num"><div class="pl-price">￥${fmtPrice(p.price)}</div></div>
      <div class="pl-state">${productBadge(p)}</div>
    </div>`).join('');

  card.innerHTML = `
    <h2>商品列表 <span class="muted">共 ${productList.total} 件 · 按发布时间倒序</span>
      <button class="btn btn-primary btn-sm" id="openPublish" style="margin-left:auto">＋ 发布新商品</button>
    </h2>
    <div class="pl-filter">
      ${STATUS_FILTERS.map(([v, label]) =>
        `<button data-status="${v}" class="${productList.status === v ? 'active' : ''}">${label}</button>`).join('')}
    </div>
    ${items.length
      ? `<div class="pl-list">${rows}</div>`
      : '<div class="empty" style="padding:18px">没有符合条件的商品</div>'}
    <div class="pager">
      <span>共 ${productList.total} 件 · 每页 ${productList.size} 条 · 第 ${productList.page} / ${productList.totalPages} 页</span>
      <button class="btn btn-ghost btn-sm" id="plPrev" ${productList.page <= 1 ? 'disabled' : ''}>上一页</button>
      <button class="btn btn-ghost btn-sm" id="plNext" ${productList.page >= productList.totalPages ? 'disabled' : ''}>下一页</button>
    </div>
  `;

  $('#openPublish').addEventListener('click', openPublish);
  card.querySelectorAll('[data-pid]').forEach((el) =>
    el.addEventListener('click', () => selectProduct(Number(el.dataset.pid)))
  );
  card.querySelectorAll('[data-status]').forEach((b) =>
    b.addEventListener('click', () => {
      if (productList.status === b.dataset.status) return;
      productList.status = b.dataset.status;
      productList.page = 1;
      lastListJson = '';
      loadProducts(true);
    })
  );
  $('#plPrev').addEventListener('click', () => {
    productList.page = Math.max(1, productList.page - 1);
    lastListJson = '';
    loadProducts(true);
  });
  $('#plNext').addEventListener('click', () => {
    productList.page = Math.min(productList.totalPages, productList.page + 1);
    lastListJson = '';
    loadProducts(true);
  });
}

function selectProduct(id) {
  if (id === selectedProductId) return;
  selectedProductId = id;
  renderProductList(); // 只重画选中态，不发请求
  loadDetail();
}

/* ---------- 发布表单（多商品：随时可发布，不再依赖「无在售商品」） ---------- */
function openPublish() {
  publishOpen = true;
  renderPublishForm();
  const el = $('#pName');
  if (el) el.focus();
}

function renderPublishForm() {
  const card = $('#publishCard');
  if (!card) return;
  if (!publishOpen) {
    card.style.display = 'none';
    card.innerHTML = '';
    return;
  }
  card.style.display = '';
  const leafReady = hasLeafCategory();
  card.innerHTML = `
    <h2>发布新商品 <span class="muted">多件商品可同时发布，各自独立排队</span></h2>
    <div class="form" style="max-width:520px">
      <div>
        <label>商品名称<span class="req">*</span></label>
        <input type="text" id="pName" maxlength="100" placeholder="不超过 100 字">
      </div>
      <div>
        <label>商品类别<span class="req">*</span></label>
        <select id="pCategory" ${leafReady ? '' : 'disabled'}>${leafOptionsHtml('')}</select>
        <div class="hint">只能挂到二级类别${leafReady ? '' : '；当前还没有二级类别，请先到「类别管理」创建'}。</div>
      </div>
      <div>
        <label>库存（件）<span class="req">*</span></label>
        <input type="number" id="pStock" min="1" step="1" value="1">
      </div>
      <div>
        <label>商品描述</label>
        <textarea id="pDesc" maxlength="2000" placeholder="描述成色、交易方式等（选填）"></textarea>
      </div>
      <div>
        <label>价格（元）<span class="req">*</span></label>
        <input type="number" id="pPrice" min="0.01" step="0.01" placeholder="大于 0，保留两位小数">
      </div>
      <div>
        <label>商品图片（选填，最多 9 张，JPG / PNG，单张 ≤ 5MB，第一张为主图）</label>
        <input type="file" id="pImage" accept="image/jpeg,image/png" multiple style="padding:8px">
        <div class="hint">可一次多选；第一张作为列表与详情页主图，其余按选择顺序在买家详情页缩略图里展示。</div>
      </div>
      <div>
        <label>商品详情（富文本，选填，支持 HTML，≤ 8000 字）</label>
        <textarea id="pRich" maxlength="8000" placeholder="可写 HTML，例如 &lt;b&gt;九成新&lt;/b&gt;、&lt;p&gt;无划痕&lt;/p&gt;、&lt;table&gt;参数表&lt;/table&gt;"></textarea>
        <div class="hint">支持 p、b、img、ul、li、h1 至 h6、table 等标签，脚本与事件属性会被过滤；第一张图片请用上方商品图片上传。</div>
      </div>
      <div class="hint">发布后商品名称 / 价格 / 描述不可修改，库存与类别可在下方详情中调整。</div>
      <div class="error" id="pError"></div>
      <div class="actions">
        <button class="btn btn-primary" id="pSubmit" ${leafReady ? '' : 'disabled'}>发布商品</button>
        <button class="btn btn-ghost" id="publishCancel">取消</button>
      </div>
    </div>
  `;
  $('#pSubmit').addEventListener('click', publishProduct);
  $('#publishCancel').addEventListener('click', () => {
    publishOpen = false;
    renderPublishForm();
  });
  // 选完图立刻给数量反馈，别等点「发布商品」才知道超了
  const imgInput = $('#pImage');
  if (imgInput) {
    imgInput.addEventListener('change', () => {
      const n = imgInput.files.length;
      const box = $('#pError');
      if (box) box.textContent = n > 9 ? `已选 ${n} 张，图片最多 9 张` : '';
    });
  }
}

/* ---------- 选中商品的详情 ---------- */
/** 数据没变就不重绘：避免 5 秒轮询把详情卡整块重建（图片闪烁、缩略图选中态被重置） */
function renderDetailIfChanged() {
  const sig = JSON.stringify(selectedDetail);
  if (sig === lastDetailJson) return;
  lastDetailJson = sig;
  renderDetail();
}

async function loadDetail() {
  if (selectedProductId == null) {
    selectedDetail = null;
    renderDetailIfChanged();
    return;
  }
  const id = selectedProductId;
  const row = productList.items.find((p) => p.id === id);
  if (!row) {
    selectedDetail = null;
    renderDetailIfChanged();
    return;
  }

  let intents = [];
  let intentsError = false;
  try {
    const r = await api(`/api/seller/products/${id}/intents`);
    intents = r.items || [];
  } catch (e) {
    // 已经切到别的商品时，别用这次失败覆盖新详情
    if (id !== selectedProductId) return;
    // 不能静默：否则请求失败会被渲染成「暂无买家提交意向」，卖家会误判没人排队
    intentsError = true;
  }
  if (id !== selectedProductId) return;   // 等待期间用户已切换商品，丢弃旧结果

  const images = await resolveProductImages(row);
  if (id !== selectedProductId) return;

  const queue = intents.filter((i) => i.status === 'queued');
  const currentDeal = intents.find((i) => i.status === 'in_transaction') || null;
  // 待处理 = 交易失败且未处置。disposed 由 .../{id}/intents 下发；
  // 字段缺失（未 true）时按未处置展示，重复点由后端「该意向无需处理」拦下，不会写坏数据。
  const pendingFailed = intents.filter((i) => i.status === 'failed' && i.disposed !== true);

  selectedDetail = {
    product: {
      id: row.id,
      name: row.name,
      price: row.price,
      stock: row.stock,
      status: row.status,
      // 下架原因：SOLD_OUT = 售罄自动下架（可补货恢复）/ MANUAL = 手动下架；在售为 null。
      // renderOps 与详情卡都靠它区分两种下架，不透传售罄商品会被误锁。
      offShelfReason: row.offShelfReason == null ? null : row.offShelfReason,
      imageUrl: row.imageUrl || null,
      images,
      description: row.description || '',
      categoryId: row.categoryId == null ? null : row.categoryId,
      publishedAt: row.createdAt,
    },
    queue,
    currentDeal,
    pendingFailed,
    intentsError,
  };
  renderDetailIfChanged();
}

function renderDetail() {
  const card = $('#currentProductCard');
  const queueCard = $('#queueCard');
  const pendingCard = $('#pendingCard');
  const opsCard = $('#opsCard');

  if (!selectedDetail) {
    card.innerHTML = `<h2>商品详情</h2><div class="empty" style="padding:18px">${productList.items.length
      ? '从上方列表选择一件商品查看详情'
      : '还没有商品，点上方「＋ 发布新商品」发布第一件'}</div>`;
    queueCard.innerHTML = '<h2>意向购买人</h2><div class="empty" style="padding:18px">暂无在售商品</div>';
    pendingCard.style.display = 'none';
    opsCard.style.display = 'none';
    opsCard.innerHTML = '';
    return;
  }

  const d = selectedDetail;
  const p = d.product;

  // 图集：接口没给 images 时退化为单张主图；无图仍用占位图标
  const pics = Array.isArray(p.images) && p.images.length
    ? p.images
    : (p.imageUrl ? [p.imageUrl] : []);
  const pic = pics.length
    ? `<img src="${esc(pics[0])}" alt="">`
    : `<svg width="70" height="70" viewBox="0 0 24 24" fill="none" stroke="#b8c1d4" stroke-width="1.4"><rect x="3" y="3" width="18" height="18" rx="3"/><circle cx="9" cy="9" r="2"/><path d="M3.5 18l5-5 3.5 3.5L16 12l4.5 4.5"/></svg>`;
  const thumbs = pics.length > 1
    ? `<div class="thumbs">${pics.map((src, i) =>
        `<button type="button" class="thumb${i === 0 ? ' active' : ''}" data-src="${esc(src)}" title="第 ${i + 1} 张 · 共 ${pics.length} 张"><img src="${esc(src)}" alt="第 ${i + 1} 张"><span class="thumb-no">${i + 1}</span></button>`).join('')}</div>`
    : '';
  const picTip = pics.length > 1
    ? `<div class="pic-tip">共 ${pics.length} 张 · 第 1 张为主图</div>`
    : '';

  let dealInfo = '';
  if (d.currentDeal) {
    /* 迭代 3（需求 B）：订单取代排队，「标记交易成功 / 失败」按钮已删（SRS B.1.1）；
       遗留意向数据仅作历史展示，交易推进一律走「订单管理」标签页 */
    dealInfo = `
      <div class="deal-banner">
        🤝 历史交易对象（队首）：${esc(d.currentDeal.username || d.currentDeal.name || '—')} · ${esc(d.currentDeal.phone || '—')}
        　<span class="muted">意向提交于 ${fmtTime(d.currentDeal.submittedAt)}</span>
      </div>
      <div class="hint" style="margin-top:10px;color:var(--text-2);font-size:12px">迭代 3 起交易通过「订单管理」推进状态，本条意向为迭代 2 遗留数据，仅作展示。</div>
    `;
  } else if (p.status === 'on_sale') {
    dealInfo = `
      <div class="actions">
        <button class="btn btn-ghost" id="offshelfBtn">手动下架</button>
      </div>
      <div class="hint" style="margin-top:10px;color:var(--text-2);font-size:12px">买家通过购物车下单后，订单状态在「订单管理」中推进。</div>
    `;
  } else if (p.status === 'off_shelf' && p.offShelfReason === 'SOLD_OUT') {
    /* 售罄自动下架：不提供「重新上架」按钮——后端 onshelf 对售罄商品返回
       400「售罄商品请先补库存」，正确恢复路径是下方「库存与类别」补货 ≥ 1 自动回在售 */
    dealInfo = `
      <div class="hint-banner">商品已售罄：仍留在本列表中，补货 ≥ 1 件即自动恢复在售（下方「库存与类别」可直接补货）。</div>
    `;
  } else if (p.status === 'off_shelf') {
    dealInfo = `
      <div class="actions">
        <button class="btn btn-primary" id="onshelfBtn">重新上架</button>
      </div>
      <div class="hint" style="margin-top:10px;color:var(--text-2);font-size:12px">已下架商品进入历史记录，重新上架后回到在售列表。</div>
    `;
  }

  card.innerHTML = `
    <h2>商品详情 ${productBadge(p)}
      <span class="muted" style="margin-left:auto;font-size:12px;font-weight:400">#${p.id}</span>
    </h2>
    ${dealInfo}
    <div class="divider"></div>
    <div class="product">
      <div class="gallery">
        <div class="pic">${pic}</div>
        ${thumbs}
        ${picTip}
      </div>
      <div class="info">
        <div class="name">${esc(p.name)}</div>
        <div class="price"><small>￥</small>${fmtPrice(p.price)}</div>
        <div class="desc" style="font-size:13px;color:var(--text-2)">库存 ${p.stock == null ? 0 : p.stock} 件　类别：${p.categoryId ? esc(categoryLabel(p.categoryId)) : '—'}</div>
        ${p.description ? `<div class="desc">${esc(p.description)}</div>` : ''}
        <div class="meta">发布时间：${fmtTime(p.publishedAt)}</div>
      </div>
    </div>
  `;

  // 主图加载失败（文件缺失 / 服务端未映射上传目录）降级为文字，不显示浏览器破图图标；
  // 缩略图加载失败只隐藏该张，其余仍可点
  const gallery = card.querySelector('.gallery');
  const picBox = gallery && gallery.querySelector('.pic');
  const bindMainPicError = () => {
    const img = picBox && picBox.querySelector('img');
    if (!img) return;
    img.addEventListener('error', () => {
      picBox.innerHTML = '<span class="muted" style="font-size:12px">图片加载失败</span>';
    });
  };
  bindMainPicError();

  if (gallery && pics.length > 1) {
    const thumbBtns = Array.from(gallery.querySelectorAll('.thumb'));
    const showPic = (idx) => {
      const btn = thumbBtns[idx];
      if (!btn) return;
      thumbBtns.forEach((b, i) => b.classList.toggle('active', i === idx));
      picIndexById.set(p.id, idx);
      picBox.innerHTML = `<img src="${esc(btn.dataset.src)}" alt="">`;
      bindMainPicError();
    };
    thumbBtns.forEach((b, i) => {
      const im = b.querySelector('img');
      if (im) im.addEventListener('error', () => { b.style.visibility = 'hidden'; });
      b.addEventListener('click', () => showPic(i));
    });
    // 5 秒轮询重绘后接着显示上次看的那张，不被打回第一张
    const keep = picIndexById.get(p.id) || 0;
    if (keep > 0) showPic(keep);
  }

  const bind = (sel, fn) => { const el = $(sel); if (el) el.addEventListener('click', fn); };
  /* 「手动冻结 / 解冻」「标记交易成功 / 失败」按钮已删（迭代 3 · 需求 B：
     冻结能力废止、订单取代排队；对应后端能力删除由商品侧登记） */
  bind('#offshelfBtn', async () => {
    if (!confirm('确认手动下架？下架后商品进入历史，队列中意向全部转为失败，不可恢复。')) return;
    await act(`/api/seller/products/${p.id}/offshelf`, {}, '商品已下架');
  });
  bind('#onshelfBtn', async () => {
    if (!confirm('确认重新上架？上架后回到在售列表，可继续接受买家下单。')) return;
    await act(`/api/seller/products/${p.id}/onshelf`, {}, '商品已重新上架');
  });

  // 意向队列
  if (d.queue.length || d.currentDeal) {
    const rows = d.queue
      .map((i, idx) => `<tr>
        <td>${i.position || idx + 1}</td><td>${esc(i.username || i.name || '—')}</td><td>${esc(i.phone || '—')}</td>
        <td>${fmtTime(i.submittedAt)}</td><td><span class="badge queued">排队中</span></td>
      </tr>`)
      .join('');
    const dealRow = d.currentDeal
      ? `<tr style="background:#fdf9f0">
          <td>—</td><td>${esc(d.currentDeal.username || d.currentDeal.name || '—')}</td><td>${esc(d.currentDeal.phone || '—')}</td>
          <td>${fmtTime(d.currentDeal.submittedAt)}</td><td><span class="badge deal">交易中</span></td>
        </tr>`
      : '';
    queueCard.innerHTML = `
      <h2>意向购买人 <span class="muted">按提交时间正序 · 先到先得 · 卖家不可自选交易对象</span></h2>
      <table class="table">
        <thead><tr><th>位次</th><th>意向人</th><th>联系电话</th><th>意向提交时间</th><th>状态</th></tr></thead>
        <tbody>${dealRow}${rows}</tbody>
      </table>
    `;
  } else if (d.intentsError) {
    queueCard.innerHTML = '<h2>意向购买人</h2><div class="empty" style="padding:18px;color:var(--danger)">意向加载失败，请刷新重试</div>';
  } else {
    queueCard.innerHTML = '<h2>意向购买人</h2><div class="empty" style="padding:18px">暂无买家提交意向</div>';
  }

  // 待处理失败意向：该商品有 failed 且未 disposed 的意向就显示。
  // 处置接口是幂等的（ProductService.dispose 对非 FAILED 或已处置直接抛「该意向无需处理」），
  // 所以允许重复点，由后端拦，前端不做二次判定，避免漏掉其他商品的失败意向。
  if (d.pendingFailed.length) {
    pendingCard.style.display = '';
    pendingCard.innerHTML = `
      <h2>待处理：交易失败的买家 <span class="muted">确认「作废」或「重新排队」（重新排队将排到队尾）</span></h2>
      <table class="table">
        <thead><tr><th>意向人</th><th>联系电话</th><th>原提交时间</th><th>操作</th></tr></thead>
        <tbody>
          ${d.pendingFailed.map((i) => `<tr>
            <td>${esc(i.username || i.name || '—')}</td><td>${esc(i.phone || '—')}</td><td>${fmtTime(i.submittedAt)}</td>
            <td class="ops-cell">
              <button class="btn btn-outline btn-sm" data-requeue="${i.id != null ? i.id : i.intentId}">重新排队</button>
              <button class="btn btn-ghost btn-sm" data-void="${i.id != null ? i.id : i.intentId}">作废</button>
            </td>
          </tr>`).join('')}
        </tbody>
      </table>
    `;
    pendingCard.querySelectorAll('[data-requeue]').forEach((b) =>
      b.addEventListener('click', async () => {
        if (!confirm('确认让该买家重新排队？重新提交时间，排到队尾。')) return;
        await act(`/api/seller/intents/${b.dataset.requeue}/dispose`, { action: 'requeue' }, '已重新排队');
      })
    );
    pendingCard.querySelectorAll('[data-void]').forEach((b) =>
      b.addEventListener('click', async () => {
        if (!confirm('确认作废该意向？作废后买家需重新提交。')) return;
        await act(`/api/seller/intents/${b.dataset.void}/dispose`, { action: 'void' }, '意向已作废');
      })
    );
  } else {
    pendingCard.style.display = 'none';
  }

  // 库存 / 改挂类别 / 全部意向
  renderOps({ detail: d });
}

/* ---------- 当前商品：库存 / 类别 / 全部意向 ---------- */
/**
 * 渲染「库存与类别」卡片。
 * 输入框正在编辑时不重绘（轮询每 5 秒一次，避免吞掉用户输入）。
 */
function renderOps(data) {
  const card = $('#opsCard');
  if (!data.detail) {
    card.style.display = 'none';
    card.innerHTML = '';
    return;
  }
  // 只保护「正在输入的控件」：若焦点停在「保存库存 / 保存类别」按钮上，保存后仍需重绘，
  // 否则卡片会一直显示旧库存/旧类别，直到用户点别处触发下一次轮询
  const ae = document.activeElement;
  if (ae && card.contains(ae) && /^(INPUT|SELECT|TEXTAREA)$/.test(ae.tagName)) return;

  const p = data.detail.product;
  // 库存锁定只针对「手动下架」：后端 loadRestockableProduct 仅拒绝 MANUAL 下架商品调库存，
  // 售罄自动下架（SOLD_OUT）明确放行，补货 ≥ 1 自动恢复在售——界面必须同步放行，否则售罄商品
  // 调不了库存、重新上架又被后端 400 拒绝，会在界面上彻底卡死。
  const stockLocked = p.status === 'off_shelf' && p.offShelfReason !== 'SOLD_OUT';
  // 已下架商品（含售罄）：后端 updateCategory 一律拒绝改挂类别，界面统一锁住
  const catLocked = p.status === 'off_shelf';
  // 当前类别取自列表项 categoryId，保存后重拉列表即刷新；
  // 老数据没挂类别时（categoryId 为 null）显示「—」，下拉从「请选择」开始
  const catKnown = p.categoryId != null;
  card.style.display = '';
  card.innerHTML = `
    <h2>库存与类别 <span class="muted">调整即时生效，可随时改回</span></h2>
    <div class="ops">
      <div class="ops-field">
        <label>库存（当前 ${p.stock == null ? 0 : p.stock} 件）</label>
        <div class="ops-line">
          <input type="number" id="stockInput" min="0" step="1" value="${p.stock == null ? 0 : p.stock}" ${stockLocked ? 'disabled' : ''}>
          <button class="btn btn-outline btn-sm" id="stockSave" ${stockLocked ? 'disabled' : ''}>保存库存</button>
        </div>
        <input type="text" id="stockReason" maxlength="200" placeholder="调整原因（选填，如：补货 / 盘点）"
               ${stockLocked ? 'disabled' : ''}
               style="width:100%;padding:9px 12px;border:1px solid var(--border);border-radius:10px;font-size:13px;font-family:inherit;background:#fbfcfe;outline:none;color:var(--text)">
        <div class="ops-hint">${stockLocked
          ? '已下架商品不可调整库存，请先在「历史记录」中重新上架。'
          : '调到 0 → 商品转为「售罄」，仍留在商品列表；补货 ≥ 1 自动恢复在售。'}</div>
      </div>
      <div class="ops-field">
        <label>所属类别（当前 ${catKnown ? esc(categoryLabel(p.categoryId)) : '—'}）</label>
        <div class="ops-line">
          <select id="catSelect" ${catLocked ? 'disabled' : ''}>${leafOptionsHtml(catKnown ? p.categoryId : '')}</select>
          <button class="btn btn-outline btn-sm" id="catSave" ${catLocked ? 'disabled' : ''}>保存类别</button>
        </div>
        <div class="ops-hint">${catKnown
          ? '只能挂到二级类别；新增类别请到「类别管理」。'
          : (catLocked
            ? '已下架商品不可改类别，请先在「历史记录」中重新上架。'
            : '该商品尚未挂类别；选择一个二级类别并保存即可。')}</div>
      </div>
    </div>
    <div class="actions">
      <button class="btn btn-ghost btn-sm" id="allIntentsBtn">查看该商品全部意向（含终态）</button>
    </div>
  `;

  $('#stockSave').addEventListener('click', () => saveStock(p));
  $('#catSave').addEventListener('click', () => saveCategory(p));
  $('#allIntentsBtn').addEventListener('click', () => showProductIntents(p));
}

/** PUT /api/seller/products/{id}/stock —— 传目标库存（非增量） */
async function saveStock(product) {
  const raw = $('#stockInput').value;
  const stock = Number(raw);
  if (!Number.isInteger(stock) || stock < 0) return toast('库存必须是 0 或正整数', 'err');
  if (stock === product.stock) return toast('库存未变化', '');
  if (stock === 0) {
    const ok = confirm('库存调为 0 后商品将转为「售罄」并留在当前商品卡片（队列中的意向同时置为售罄），补货 ≥ 1 自动恢复在售。确认继续？');
    if (!ok) return;
  }
  const reason = ($('#stockReason') && $('#stockReason').value.trim()) || null;
  try {
    const data = await api(`/api/seller/products/${product.id}/stock`, {
      method: 'PUT',
      body: reason ? { stock, reason } : { stock },
    });
    toast(`库存已更新为 ${data.stock} 件`, 'ok');
    lastListJson = '';
    loadProducts(true);
  } catch (e) {
    toast(e.message, 'err');
  }
}

/** PUT /api/seller/products/{id}/category —— 改挂二级类别 */
async function saveCategory(product) {
  const val = $('#catSelect').value;
  const categoryId = Number(val);
  if (!val || !categoryId) return toast('请选择二级类别', 'err');
  if (String(categoryId) === String(product.categoryId)) return toast('类别未变化', '');
  try {
    await api(`/api/seller/products/${product.id}/category`, { method: 'PUT', body: { categoryId } });
    toast('类别已更新', 'ok');
    lastListJson = '';
    loadProducts(true);
  } catch (e) {
    toast(e.message, 'err');
  }
}

const INTENT_STATUS = {
  queued: ['排队中', 'queued'],
  in_transaction: ['交易中', 'deal'],
  success: ['成功', 'success'],
  failed: ['失败', 'failed'],
  sold_out: ['售罄', 'off'],
  cancelled: ['已撤销', 'cancelled'],
  archived: ['已归档', 'off'],
};

/** GET /api/seller/products/{id}/intents —— 该商品全部意向（含终态） */
async function showProductIntents(product) {
  try {
    const data = await api(`/api/seller/products/${product.id}/intents`);
    const rows = (data.items || []).map((i) => {
      const [txt, cls] = INTENT_STATUS[i.status] || [i.status, 'off'];
      return `<tr>
        <td>${i.position == null ? '—' : i.position}</td>
        <td>${esc(i.username || '—')}</td>
        <td>${esc(i.phone || '—')}</td>
        <td>${fmtTime(i.submittedAt)}</td>
        <td>${fmtTime(i.dealtAt)}</td>
        <td><span class="badge ${cls}">${txt}</span></td>
      </tr>`;
    }).join('');
    const body = data.total
      ? `<div class="kv"><span class="k">商品</span><span>${esc(product.name)}</span></div>
         <div class="divider"></div>
         <table class="table">
           <thead><tr><th>位次</th><th>买家</th><th>联系电话</th><th>提交时间</th><th>交易时间</th><th>状态</th></tr></thead>
           <tbody>${rows}</tbody>
         </table>`
      : '<div class="empty" style="padding:18px">该商品还没有任何意向</div>';
    openDetail(`「${product.name}」全部意向（共 ${data.total} 笔）`, body, '');
  } catch (e) {
    toast(e.message, 'err');
  }
}

/* ---------- 通用只读明细弹窗 ---------- */
function openDetail(title, bodyHtml, pagerHtml) {
  $('#detailTitle').textContent = title;
  $('#detailBody').innerHTML = bodyHtml;
  const pager = $('#detailPager');
  if (pagerHtml) {
    pager.style.display = '';
    pager.innerHTML = pagerHtml;
  } else {
    pager.style.display = 'none';
    pager.innerHTML = '';
  }
  $('#detailMask').classList.add('show');
}

async function act(path, body, okMsg) {
  try {
    await api(path, { method: 'POST', body });
    toast(okMsg, 'ok');
    loadProducts(true);
    if (path.includes('offshelf') || path.includes('result')) loadHistory();
  } catch (e) {
    toast(e.message, 'err');
    if (e.status === 401) {
      token = '';
      localStorage.removeItem('seller_token');
      showLogin();
    } else {
      loadProducts(true);
    }
  }
}

/* ---------- 发布商品 ---------- */
// 提交流程锁：9 张图读 base64 + 请求可能要好几秒，期间按钮不禁用会被连点发出多件重复商品
let publishing = false;

async function publishProduct() {
  if (publishing) return;
  const name = $('#pName').value.trim();
  const description = $('#pDesc').value.trim();
  const price = $('#pPrice').value;
  const categoryVal = $('#pCategory') ? $('#pCategory').value : '';
  const stockVal = $('#pStock') ? $('#pStock').value : '';
  const err = $('#pError');
  err.textContent = '';
  if (!name) return (err.textContent = '商品名称必填');
  if (!categoryVal) return (err.textContent = '商品类别必填（只能挂到二级类别）');
  const stockNum = Number(stockVal);
  if (!Number.isInteger(stockNum) || stockNum < 1) return (err.textContent = '库存必须大于或等于 1');
  const priceNum = Number(price);
  if (!Number.isFinite(priceNum) || priceNum <= 0) return (err.textContent = '价格必须为大于 0 的数字');

  // 多图：逐张校验后按选择顺序读成 base64 数组；数组顺序即 sortOrder，第 1 张为主图
  const files = Array.from($('#pImage').files || []);
  if (files.length > 9) return (err.textContent = `已选 ${files.length} 张，图片最多 9 张`);

  publishing = true;
  const submitBtn = $('#pSubmit');
  if (submitBtn) {
    submitBtn.disabled = true;
    submitBtn.textContent = '发布中…';
  }
  try {
    const images = [];
    for (const f of files) {
      if (!['image/jpeg', 'image/png'].includes(f.type)) throw new Error(`第 ${images.length + 1} 张格式仅支持 JPG / PNG`);
      if (f.size > 5 * 1024 * 1024) throw new Error(`第 ${images.length + 1} 张超过 5MB`);
      images.push(await new Promise((resolve, reject) => {
        const r = new FileReader();
        r.onload = () => resolve(r.result);
        // FileReader 失败（文件被移走 / 权限）过去会变成 unhandled rejection，界面毫无反馈
        r.onerror = () => reject(new Error(`第 ${images.length + 1} 张读取失败，请重新选择`));
        r.readAsDataURL(f);
      }));
    }

    // 契约（ProductPublishRequest）：categoryId 必填二级类别、stock ≥1、images 为 base64 数组
    // 返回 {ok, id}，直接用 id 选中新商品，无需按第一行猜
    const created = await api('/api/seller/products', {
      method: 'POST',
      body: {
        name,
        description,
        price: priceNum,
        stock: stockNum,
        categoryId: Number(categoryVal),
        // 富文本详情：空串按 null 提交，后端 ProductService 会把 null 转成空串落库
        richDescription: (($('#pRich') && $('#pRich').value) || '').trim() || null,
        images,
      },
    });
    toast('商品已发布，进入在售', 'ok');
    publishOpen = false;
    renderPublishForm(); // 表单整块重建，下面的 finally 不再碰旧按钮
    productList.page = 1;
    productList.status = 'all';
    selectedProductId = created && created.id != null ? created.id : null;
    lastListJson = '';
    loadProducts(true);
  } catch (e) {
    err.textContent = e.message;
  } finally {
    publishing = false;
    if (submitBtn && submitBtn.isConnected) {
      submitBtn.disabled = false;
      submitBtn.textContent = '发布商品';
    }
  }
}

/* ---------- 历史 ---------- */
let historyPage = 1;

async function loadHistory() {
  try {
    const data = await api('/api/seller/history?page=' + historyPage);
    historyPage = data.page;
    renderHistory(data);
  } catch (e) {
    toast(e.message, 'err');
  }
}

function renderHistory(data) {
  const card = $('#historyCard');
  if (!data.items.length) {
    card.innerHTML = '<h2>历史商品</h2><div class="empty">暂无历史记录</div>';
    return;
  }
  card.innerHTML = `
    <h2>历史商品 <span class="muted">已下架档案 · 只读，不可修改；可「重新上架」恢复在售</span></h2>
    <table class="table">
      <thead><tr><th>名称</th><th>价格</th><th>发布时间</th><th>下架时间</th><th>成交件数</th><th></th></tr></thead>
      <tbody>
        ${data.items.map((h) => `<tr class="clickable" data-hist="${h.id}">
          <td>${esc(h.name)}</td>
          <td>￥${fmtPrice(h.price)}</td>
          <td>${fmtTime(h.publishedAt)}</td>
          <td>${fmtTime(h.closedAt)}</td>
          <td>${h.completedQuantity == null ? 0 : h.completedQuantity}</td>
          <td class="ops-cell">
            <button class="btn btn-outline btn-sm" data-view="${h.id}">查看订单</button>
            <button class="btn btn-ghost btn-sm" data-onshelf="${h.id}" data-name="${esc(h.name)}">重新上架</button>
          </td>
        </tr>`).join('')}
      </tbody>
    </table>
    <div class="pager">
      <span>共 ${data.total} 件 · 第 ${data.page} / ${data.totalPages} 页</span>
      <button class="btn btn-ghost btn-sm" id="prevPage" ${data.page <= 1 ? 'disabled' : ''}>上一页</button>
      <button class="btn btn-ghost btn-sm" id="nextPage" ${data.page >= data.totalPages ? 'disabled' : ''}>下一页</button>
    </div>
  `;
  card.querySelectorAll('[data-hist]').forEach((tr) =>
    tr.addEventListener('click', () => showHistoryDetail(Number(tr.dataset.hist)))
  );
  // 行内操作按钮：阻止冒泡，避免同时触发整行的「查看意向」
  card.querySelectorAll('[data-view]').forEach((b) =>
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      showHistoryDetail(Number(b.dataset.view));
    })
  );
  card.querySelectorAll('[data-onshelf]').forEach((b) =>
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      onshelfProduct(Number(b.dataset.onshelf), b.dataset.name);
    })
  );
  const prev = $('#prevPage');
  const next = $('#nextPage');
  if (prev) prev.addEventListener('click', () => { historyPage--; loadHistory(); });
  if (next) next.addEventListener('click', () => { historyPage++; loadHistory(); });
}

/* 迭代 3（L3-4 订单口径）：历史档案展示关联订单明细而非意向流水，
   result 后端已直接下发中文（交易完成 / 已取消），无需状态码映射表 */
async function showHistoryDetail(productId) {
  try {
    const data = await api('/api/seller/history/' + productId);
    $('#histTitle').textContent = `「${data.product.name}」关联订单`;
    const orders = Array.isArray(data.orders) ? data.orders : [];
    $('#histDetail').innerHTML = `
      <div class="kv"><span class="k">价格</span><span>￥${fmtPrice(data.product.price)}</span></div>
      <div class="kv"><span class="k">发布时间</span><span>${fmtTime(data.product.publishedAt)}</span></div>
      <div class="kv"><span class="k">下架时间</span><span>${fmtTime(data.product.closedAt)}</span></div>
      <div class="kv"><span class="k">成交件数</span><span>${data.product.completedQuantity == null ? 0 : data.product.completedQuantity} 件</span></div>
      <div class="kv"><span class="k">最后成交时间</span><span>${fmtTime(data.product.lastDealAt)}</span></div>
      ${data.product.description ? `<div class="kv"><span class="k">描述</span><span>${esc(data.product.description)}</span></div>` : ''}
      <div class="divider"></div>
      ${orders.length ? `
        <table class="table">
          <thead><tr><th>订单号</th><th>买家</th><th>件数</th><th>单价</th><th>总金额</th><th>结果</th><th>下单时间</th></tr></thead>
          <tbody>
            ${orders.map((o) => `<tr>
              <td>${esc(o.orderNo == null ? '—' : o.orderNo)}</td><td>${esc(o.buyerUsername || '—')}</td>
              <td>${o.quantity}</td><td>￥${fmtPrice(o.unitPrice)}</td><td>￥${fmtPrice(o.totalAmount)}</td>
              <td><span class="badge ${o.result === '交易完成' ? 'success' : 'off'}">${esc(o.result)}</span></td>
              <td>${fmtTime(o.createdAt)}</td>
            </tr>`).join('')}
          </tbody>
        </table>` : '<div class="empty" style="padding:18px">该商品暂无关联订单（只统计交易完成 / 已取消的终态订单）</div>'}
    `;
    $('#histMask').classList.add('show');
  } catch (e) {
    toast(e.message, 'err');
  }
}

/** POST /api/seller/products/{id}/onshelf —— 仅手动下架（off_shelf）商品可重新上架 */
async function onshelfProduct(id, name) {
  if (!confirm(`确认重新上架「${name}」？上架后回到「当前商品」，可继续接受买家意向。`)) return;
  try {
    await api(`/api/seller/products/${id}/onshelf`, { method: 'POST', body: {} });
    toast('商品已重新上架', 'ok');
    lastListJson = '';
    loadHistory();
    loadProducts(true);
  } catch (e) {
    toast(e.message, 'err');
  }
}

/* ---------- 类别管理（A.1.2：两级类别的增 / 改名 / 删） ---------- */
async function loadCategoryTree() {
  await loadCategories(true);
  renderCategoryForm();
  renderCategoryTree();
}

function renderCategoryForm() {
  const card = $('#categoryFormCard');
  const parents = categoryTree.map((c) => `<option value="${c.id}">${esc(c.name)}</option>`).join('');
  card.innerHTML = `
    <h2>新增类别 <span class="muted">两级结构 · 同级不允许重名</span></h2>
    <div class="form" style="max-width:520px">
      <div>
        <label>类别名称<span class="req">*</span></label>
        <input type="text" id="catNewName" maxlength="50" placeholder="不超过 50 字">
      </div>
      <div>
        <label>父级类别</label>
        <select id="catNewParent">
          <option value="">（无 · 新建一级类别）</option>
          ${parents}
        </select>
        <div class="hint">选「（无）」建一级类别；选某个一级类别则在其下建二级类别。</div>
      </div>
      <div class="error" id="catNewError"></div>
      <button class="btn btn-primary" id="catNewSubmit">新增类别</button>
    </div>
  `;
  $('#catNewSubmit').addEventListener('click', createCategory);
  $('#catNewName').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') createCategory();
  });
}

function renderCategoryTree() {
  const card = $('#categoryTreeCard');
  if (!categoryTree.length) {
    card.innerHTML = '<h2>类别树</h2><div class="empty">暂无类别，请先新增一级类别</div>';
    return;
  }
  const leafCount = categoryTree.reduce((s, c) => s + (c.children || []).length, 0);
  const nodes = categoryTree
    .map((c) => {
      const kids = c.children || [];
      const childHtml = kids.length
        ? kids
            .map(
              (k) => `
        <div class="cat-child" data-id="${k.id}" data-name="${esc(k.name)}">
          <span class="cat-tag l2">二级</span>
          <span class="cat-title">${esc(k.name)}</span>
          <span class="cat-actions">
            <button class="btn btn-ghost btn-sm" data-act="rename">改名</button>
            <button class="btn btn-ghost btn-sm" data-act="del">删除</button>
          </span>
        </div>`
            )
            .join('')
        : '<div class="cat-child"><span class="cat-title muted">暂无二级类别</span></div>';
      return `
      <div class="cat-node" data-id="${c.id}" data-name="${esc(c.name)}">
        <div class="cat-line">
          <span class="cat-tag">一级</span>
          <span class="cat-title">${esc(c.name)}</span>
          <span class="cat-count">${kids.length} 个二级类别</span>
          <span class="cat-actions">
            <button class="btn btn-ghost btn-sm" data-act="rename">改名</button>
            <button class="btn btn-ghost btn-sm" data-act="del">删除</button>
          </span>
        </div>
        <div class="cat-children">${childHtml}</div>
      </div>`;
    })
    .join('');

  card.innerHTML = `
    <h2>类别树 <span class="muted">共 ${categoryTree.length} 个一级 · ${leafCount} 个二级 · 有子类别或已挂商品时后端会拒绝删除</span></h2>
    <div class="cat-tree">${nodes}</div>
  `;
  card.querySelectorAll('[data-act]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const holder = btn.closest('[data-id]');
      const id = Number(holder.dataset.id);
      const name = holder.dataset.name;
      if (btn.dataset.act === 'rename') startRenameCat(holder, id, name);
      else deleteCategory(id, name);
    });
  });
}

/** 行内改名：把该节点的名称换成输入框 */
function startRenameCat(holder, id, name) {
  const titleEl = holder.querySelector('.cat-title');
  if (!titleEl || holder.querySelector('.cat-rename-input')) return;
  titleEl.outerHTML = `<input class="cat-rename-input" value="${esc(name)}" maxlength="50">`;
  const input = holder.querySelector('.cat-rename-input');
  const actions = holder.querySelector('.cat-actions');
  actions.innerHTML = `
    <button class="btn btn-outline btn-sm" data-save>保存</button>
    <button class="btn btn-ghost btn-sm" data-cancel>取消</button>`;
  input.focus();
  input.select();
  const submit = () => renameCategory(id, input.value);
  actions.querySelector('[data-save]').addEventListener('click', submit);
  actions.querySelector('[data-cancel]').addEventListener('click', () => renderCategoryTree());
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') submit();
    if (e.key === 'Escape') renderCategoryTree();
  });
}

/** POST /api/seller/categories —— parentId 为空建一级，非空建二级 */
async function createCategory() {
  const name = $('#catNewName').value.trim();
  const parentVal = $('#catNewParent').value;
  const err = $('#catNewError');
  err.textContent = '';
  if (!name) return (err.textContent = '类别名称必填');
  try {
    await api('/api/seller/categories', {
      method: 'POST',
      body: { name, parentId: parentVal ? Number(parentVal) : null },
    });
    toast(parentVal ? '二级类别已创建' : '一级类别已创建', 'ok');
    $('#catNewName').value = '';
    await loadCategoryTree();
    lastListJson = '';
    loadProducts(true);
  } catch (e) {
    err.textContent = e.message;
  }
}

/** PUT /api/seller/categories/{id} —— 仅改名 */
async function renameCategory(id, name) {
  const n = String(name || '').trim();
  if (!n) return toast('类别名称必填', 'err');
  try {
    await api(`/api/seller/categories/${id}`, { method: 'PUT', body: { name: n } });
    toast('类别已改名', 'ok');
    await loadCategoryTree();
    lastListJson = '';
    loadProducts(true);
  } catch (e) {
    toast(e.message, 'err');
  }
}

/** DELETE /api/seller/categories/{id} —— 失败时原样提示后端文案 */
async function deleteCategory(id, name) {
  if (!confirm(`确认删除类别「${name}」？\n若该类下还有子类别或商品，后端会拒绝并给出原因。`)) return;
  try {
    await api(`/api/seller/categories/${id}`, { method: 'DELETE' });
    toast('类别已删除', 'ok');
    await loadCategoryTree();
    lastListJson = '';
    loadProducts(true);
  } catch (e) {
    toast(e.message, 'err');
  }
}

/* ---------- 客户（按客户看购买历史） ---------- */
let customers = [];
let customerPage = 1;
const CUSTOMER_PAGE_SIZE = 10;
let customerSpend = {};   /* username -> 已完成订单累计实付（判断会员等级，口径同后端 sumCompletedSpent） */

/* 会员等级：按 /api/seller/orders 全量已完成订单汇总（状态 COMPLETED 的 totalAmount 之和），
   再用 enums.js 的 memberLevelBySpent 判档（1000 银卡 / 5000 金卡，与后端 MemberLevel 一致） */
async function loadCustomerSpend() {
  const map = {};
  try {
    let page = 1;
    let last = 1;
    do {
      const d = await api('/api/seller/orders?page=' + page);
      (d.items || []).forEach((o) => {
        if (o.status === 'COMPLETED' && o.buyerUsername) {
          map[o.buyerUsername] = Math.round(((map[o.buyerUsername] || 0) + Number(o.totalAmount || 0)) * 100) / 100;
        }
      });
      last = d.totalPages || 1;
      page++;
    } while (page <= last && page <= 50);
  } catch (e) { /* 订单取不到时会员列显示「—」，不影响客户列表 */ }
  return map;
}

/** GET /api/seller/customers —— 接口返回全量（无分页参数），此处按 10 条/页本地分页 */
async function loadCustomers() {
  try {
    const [data, spendMap] = await Promise.all([api('/api/seller/customers'), loadCustomerSpend()]);
    customers = data.items || [];
    customerSpend = spendMap || {};
    customerPage = 1;
    renderCustomers();
  } catch (e) {
    toast(e.message, 'err');
  }
}

function renderCustomers() {
  const card = $('#customersCard');
  if (!customers.length) {
    card.innerHTML = '<h2>客户</h2><div class="empty">暂无注册买家</div>';
    return;
  }
  const totalPages = Math.max(1, Math.ceil(customers.length / CUSTOMER_PAGE_SIZE));
  customerPage = Math.min(Math.max(1, customerPage), totalPages);
  const start = (customerPage - 1) * CUSTOMER_PAGE_SIZE;
  const rows = customers
    .slice(start, start + CUSTOMER_PAGE_SIZE)
    .map((b) => {
      const spent = Number(customerSpend[b.username] || 0);
      const lv = J4Enum.memberLevelBySpent(spent);
      const memKey = String(lv.key || 'REGULAR').toLowerCase();
      return `<tr class="clickable" data-buyer="${b.id}" data-name="${esc(b.username)}">
        <td>${esc(b.username)}</td>
        <td>${esc(b.phone)}</td>
        <td><span class="mem-badge mem-${memKey}" title="已完成订单累计实付 ￥${spent.toFixed(2)}">${esc(lv.label)}</span></td>
        <td>${b.defaultLocation ? esc(b.defaultLocation) : '<span class="muted">未填写</span>'}</td>
        <td>${fmtTime(b.createdAt)}</td>
        <td><button class="btn btn-outline btn-sm" data-detail="${b.id}">查看意向流水</button></td>
      </tr>`;
    })
    .join('');

  card.innerHTML = `
    <h2>客户 <span class="muted">共 ${customers.length} 位 · 按注册时间倒序 · 每页 ${CUSTOMER_PAGE_SIZE} 位</span></h2>
    <table class="table">
      <thead><tr><th>用户名</th><th>联系电话</th><th>会员等级</th><th>默认交易地点</th><th>注册时间</th><th></th></tr></thead>
      <tbody>${rows}</tbody>
    </table>
    <div class="pager">
      <span>第 ${customerPage} / ${totalPages} 页</span>
      <button class="btn btn-ghost btn-sm" id="cusPrev" ${customerPage <= 1 ? 'disabled' : ''}>上一页</button>
      <button class="btn btn-ghost btn-sm" id="cusNext" ${customerPage >= totalPages ? 'disabled' : ''}>下一页</button>
    </div>
  `;

  const open = (id, name) => showCustomerHistory(id, name, 1);
  card.querySelectorAll('[data-buyer]').forEach((tr) =>
    tr.addEventListener('click', () => open(Number(tr.dataset.buyer), tr.dataset.name))
  );
  card.querySelectorAll('[data-detail]').forEach((b) =>
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      const tr = b.closest('[data-buyer]');
      open(Number(b.dataset.detail), tr.dataset.name);
    })
  );
  const prev = $('#cusPrev');
  const next = $('#cusNext');
  if (prev) prev.addEventListener('click', () => { customerPage--; renderCustomers(); });
  if (next) next.addEventListener('click', () => { customerPage++; renderCustomers(); });
}

/** GET /api/seller/customers/{id}/history?page=n —— 后端已分页，10 条/页 */
async function showCustomerHistory(buyerId, username, page) {
  try {
    const data = await api(`/api/seller/customers/${buyerId}/history?page=${page || 1}`);
    const rows = (data.items || [])
      .map((i) => {
        const [txt, cls] = INTENT_STATUS[i.status] || [i.status, 'off'];
        return `<tr>
          <td>${esc(i.productName || '—')}</td>
          <td>${fmtTime(i.submittedAt)}</td>
          <td>${fmtTime(i.dealtAt)}</td>
          <td><span class="badge ${cls}">${txt}</span></td>
        </tr>`;
      })
      .join('');
    const body = data.total
      ? `<table class="table">
           <thead><tr><th>商品</th><th>提交时间</th><th>交易时间</th><th>交易结果</th></tr></thead>
           <tbody>${rows}</tbody>
         </table>`
      : '<div class="empty" style="padding:18px">该客户还没有提交过意向</div>';
    const pagerHtml = data.totalPages > 1
      ? `<span>共 ${data.total} 条 · 第 ${data.page} / ${data.totalPages} 页</span>
         <button class="btn btn-ghost btn-sm" data-page="${data.page - 1}" ${data.page <= 1 ? 'disabled' : ''}>上一页</button>
         <button class="btn btn-ghost btn-sm" data-page="${data.page + 1}" ${data.page >= data.totalPages ? 'disabled' : ''}>下一页</button>`
      : '';
    openDetail(`「${username}」意向流水`, body, pagerHtml);
    $('#detailPager')
      .querySelectorAll('[data-page]')
      .forEach((b) =>
        b.addEventListener('click', () => showCustomerHistory(buyerId, username, Number(b.dataset.page)))
      );
  } catch (e) {
    toast(e.message, 'err');
  }
}

/* ---------- 修改密码 ---------- */
async function changePassword() {
  const oldPassword = $('#oldPwd').value;
  const newPassword = $('#newPwd').value;
  const newPassword2 = $('#newPwd2').value;
  const err = $('#pwdError');
  err.textContent = '';
  if (!oldPassword || !newPassword) return (err.textContent = '请填写完整');
  if (newPassword.length < 8) return (err.textContent = '新密码长度不能少于 8 位');
  if (newPassword !== newPassword2) return (err.textContent = '两次输入的新密码不一致');
  try {
    await api('/api/seller/password', { method: 'POST', body: { oldPassword, newPassword } });
    $('#pwdMask').classList.remove('show');
    toast('密码修改成功', 'ok');
  } catch (e) {
    err.textContent = e.message;
  }
}

/* ---------- 订单管理（迭代 3 J3-5 → 迭代 4 J4-4：7 业务态 + 已取消、发货、物流更新） ----------
   接口（2026-12-15 已合入 develop）：
   GET  /api/seller/orders?page=&status=        商家订单列表（每页 10、倒序；status 取 8 个枚举名）
   POST /api/seller/orders/{id}/advance         仅 PAID→CONFIRMED→PREPARED（单向逐级）
   POST /api/seller/orders/{id}/ship            {carrier:"SF|ZHONGTO|YUANTO", trackingNo} 发货 → SHIPPING
   POST /api/seller/orders/{id}/cancel          交易完成前（含 SHIPPING）可取消
   POST /api/seller/orders/batch-cancel         {orderIds:[..]} 全部可取消才执行；否则 400 + failed[]
   GET  /api/seller/orders/{orderId}/shipment   商家查物流（未发货返回待发货视图）
   POST /api/seller/orders/{orderId}/shipment/status     {status} 四态严格单向推进（无回退）
   PUT  /api/seller/orders/{orderId}/shipment/tracking-no {trackingNo} 运单号只能修改一次 */
const ORDER_STATUS_META = J4Enum.order.meta;
const ORDER_STATUS_LABEL = (s) => (ORDER_STATUS_META[s] ? ORDER_STATUS_META[s].label : s);
/* 商家可取消窗口：交易完成前全部状态（含开始发货） */
const SELLER_CANCELLABLE = ['PLACED', 'PENDING_PAYMENT', 'PAID', 'CONFIRMED', 'PREPARED', 'SHIPPING'];
/* 推进链（OrderService.advance）：只推进到商家确认、备货完成；备货完成后走「发货」 */
const NEXT_STATUS = { PAID: 'CONFIRMED', CONFIRMED: 'PREPARED' };

const orderList = { page: 1, status: '', items: [], total: 0 };

async function loadOrders(force) {
  try {
    const q = `?page=${orderList.page}${orderList.status ? `&status=${orderList.status}` : ''}`;
    const data = await api('/api/seller/orders' + q);
    orderList.page = data.page;
    orderList.total = data.total;
    orderList.items = data.items || [];
    renderOrders();
  } catch (e) {
    $('#ordersCard').innerHTML = `<h2>订单管理</h2><div class="empty" style="padding:18px">${esc(e.message)}</div>`;
  }
}

const FAIL_REASON_TEXT = {
  NOT_FOUND: '订单不存在',
  DUPLICATE: '重复提交',
  COMPLETED: '交易已完成，不可取消',
  CANCELLED: '订单已取消',
};

function renderOrders() {
  const card = $('#ordersCard');
  const totalPages = Math.max(Math.ceil(orderList.total / 10), 1);
  const statusOptions = Object.keys(ORDER_STATUS_META)
    .map((s) => `<option value="${s}" ${orderList.status === s ? 'selected' : ''}>${ORDER_STATUS_META[s].label}</option>`)
    .join('');

  if (!orderList.items.length) {
    card.innerHTML = `
      <h2>订单管理 <span class="muted">推进 · 发货 · 物流更新 · 取消；可批量取消未完成订单</span></h2>
      <div class="order-filter">
        状态筛选
        <select id="orderStatusFilter">
          <option value="" ${orderList.status ? '' : 'selected'}>全部</option>
          ${statusOptions}
        </select>
      </div>
      <div class="empty" style="padding:18px">${orderList.status ? '该状态下暂无订单' : '还没有订单'}</div>
      <div class="pager">
        <span>共 ${orderList.total} 单 · 第 ${orderList.page} / ${totalPages} 页</span>
        <button class="btn btn-ghost btn-sm" id="oPrev" ${orderList.page <= 1 ? 'disabled' : ''}>上一页</button>
        <button class="btn btn-ghost btn-sm" id="oNext" ${orderList.page >= totalPages ? 'disabled' : ''}>下一页</button>
      </div>
    `;
    bindOrderPager();
    return;
  }

  card.innerHTML = `
    <h2>订单管理 <span class="muted">状态单向推进 · 备货完成后发货 → 物流四态单向更新（不提供回退） · 交易完成前（含开始发货）可取消 · 支持批量取消</span></h2>
    <div class="order-filter">
      状态筛选
      <select id="orderStatusFilter">
        <option value="" ${orderList.status ? '' : 'selected'}>全部</option>
        ${statusOptions}
      </select>
    </div>
    <div class="batch-bar" id="batchBar">
      <label class="cart-all"><input type="checkbox" id="ckAllOrders"> 全选本页可取消订单</label>
      <span class="muted" id="selCount">已勾选 0 单</span>
      <span style="flex:1"></span>
      <button type="button" class="btn btn-danger btn-sm" id="batchCancelBtn" disabled>批量取消选中订单</button>
    </div>
    <div class="table-scroll">
    <table class="table">
      <thead><tr>
        <th style="width:34px"></th><th>订单号</th><th>买家</th><th>商品明细</th><th>金额</th><th>下单时间</th><th>状态</th><th>操作</th>
      </tr></thead>
      <tbody>
        ${orderList.items.map((o) => {
          const cancellable = SELLER_CANCELLABLE.includes(o.status);
          const next = NEXT_STATUS[o.status];
          const isPrepared = o.status === 'PREPARED';
          const shipped = o.status === 'SHIPPING' || o.status === 'COMPLETED';
          const meta = ORDER_STATUS_META[o.status] || { label: o.status, cls: 'st-placed' };
          return `<tr class="${o.status === 'CANCELLED' ? 'row-locked' : ''}" data-oid="${esc(o.orderId)}">
            <td><input type="checkbox" class="order-ck" data-oid="${esc(o.orderId)}" ${cancellable ? '' : 'disabled'}></td>
            <td class="order-no-cell">${esc(o.orderNo)}</td>
            <td>${esc(o.buyerUsername || '—')}</td>
            <td class="order-items-cell">${(o.items || []).map((it) =>
              `<div>${esc(it.productName || ('商品 #' + it.productId))} × ${esc(it.quantity)}</div>`).join('')}</td>
            <td>￥${fmtPrice(o.totalAmount)}</td>
            <td class="nowrap">${fmtTime(o.createdAt)}</td>
            <td><span class="order-badge ${meta.cls}">${esc(meta.label)}</span></td>
            <td class="ops-cell">
              ${next ? `<button class="btn btn-primary btn-sm" data-advance="${esc(o.orderId)}">推进到${ORDER_STATUS_LABEL(next)}</button>` : ''}
              ${isPrepared ? `<button class="btn btn-primary btn-sm" data-shipbtn="${esc(o.orderId)}">发货</button>` : ''}
              ${shipped ? `<button class="btn btn-outline btn-sm" data-logi="${esc(o.orderId)}">${o.status === 'SHIPPING' ? '物流更新' : '查看物流'}</button>` : ''}
              ${cancellable ? `<button class="btn btn-ghost btn-sm" data-cancel="${esc(o.orderId)}">取消</button>` : ''}
              ${!next && !isPrepared && !shipped && !cancellable ? '<span class="muted">—</span>' : ''}
            </td>
          </tr>`;
        }).join('')}
      </tbody>
    </table>
    </div>
    <div class="pager">
      <span>共 ${orderList.total} 单 · 第 ${orderList.page} / ${totalPages} 页</span>
      <button class="btn btn-ghost btn-sm" id="oPrev" ${orderList.page <= 1 ? 'disabled' : ''}>上一页</button>
      <button class="btn btn-ghost btn-sm" id="oNext" ${orderList.page >= totalPages ? 'disabled' : ''}>下一页</button>
    </div>
  `;
  bindOrderPager();
  bindOrderRowActions();
}

function bindOrderPager() {
  const sel = $('#orderStatusFilter');
  if (sel) sel.addEventListener('change', () => {
    orderList.status = sel.value;
    orderList.page = 1;
    loadOrders();
  });
  const prev = $('#oPrev');
  const next = $('#oNext');
  if (prev) prev.addEventListener('click', () => { orderList.page--; loadOrders(); });
  if (next) next.addEventListener('click', () => { orderList.page++; loadOrders(); });
}

function selectedOrderIds() {
  return Array.from(document.querySelectorAll('#ordersCard .order-ck:checked'))
    .map((ck) => Number(ck.dataset.oid));
}

function updateBatchBar() {
  const n = selectedOrderIds().length;
  const cnt = $('#selCount');
  const btn = $('#batchCancelBtn');
  if (cnt) cnt.textContent = `已勾选 ${n} 单`;
  if (btn) btn.disabled = !n;
}

function bindOrderRowActions() {
  const card = $('#ordersCard');
  card.querySelectorAll('.order-ck').forEach((ck) => ck.addEventListener('change', updateBatchBar));
  const all = $('#ckAllOrders');
  if (all) all.addEventListener('change', () => {
    card.querySelectorAll('.order-ck').forEach((ck) => {
      if (!ck.disabled) ck.checked = all.checked;
    });
    updateBatchBar();
  });
  card.querySelectorAll('[data-advance]').forEach((b) =>
    b.addEventListener('click', () => advanceOrder(Number(b.dataset.advance)))
  );
  card.querySelectorAll('[data-shipbtn]').forEach((b) =>
    b.addEventListener('click', () => openShipModal(Number(b.dataset.shipbtn)))
  );
  card.querySelectorAll('[data-logi]').forEach((b) =>
    b.addEventListener('click', () => openLogiModal(Number(b.dataset.logi)))
  );
  card.querySelectorAll('[data-cancel]').forEach((b) =>
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      cancelOneOrder(Number(b.dataset.cancel));
    })
  );
  const batchBtn = $('#batchCancelBtn');
  if (batchBtn) batchBtn.addEventListener('click', batchCancelOrders);
}

/** 推进（A1~A4）：单向逐级、不可跳级不可回退；推进不改库存 */
async function advanceOrder(orderId) {
  if (!confirm('确认推进该订单到下一状态？状态推进不可回退。')) return;
  try {
    const data = await api(`/api/seller/orders/${orderId}/advance`, { method: 'POST', body: {} });
    toast(`已推进到「${(ORDER_STATUS_META[data.status] || {}).label || data.status}」`, 'ok');
    loadOrders();
  } catch (e) {
    toast(e.message, 'err');
  }
}

/** 商家单笔取消（C2）：交易完成前均可、含开始发货；买家侧不展示取消理由（G3） */
async function cancelOneOrder(orderId) {
  if (!confirm('确认取消该订单？取消后整单作废、商品回补库存，此操作不可恢复。')) return;
  try {
    await api(`/api/seller/orders/${orderId}/cancel`, { method: 'POST', body: {} });
    toast('订单已取消，库存已回补', 'ok');
    loadOrders();
  } catch (e) {
    toast(e.message, 'err');
  }
}

/**
 * 批量取消（C3 / G5）：失败时后端返回 400 + {ok:false, failed:[{orderId,reason}]}，
 * api() 通用包装拿不到失败清单，这里单独 fetch 解析，并把失败清单写进页面提示。
 */
async function batchCancelOrders() {
  const ids = selectedOrderIds();
  if (!ids.length) return;
  if (!confirm(`确认批量取消选中的 ${ids.length} 笔订单？\n整批一次执行：任一订单不可取消则整批不执行、状态与库存都不变。`)) return;
  const btn = $('#batchCancelBtn');
  btn.disabled = true;
  try {
    const res = await fetch('/api/seller/orders/batch-cancel', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Token': token },
      body: JSON.stringify({ orderIds: ids }),
    });
    const data = await res.json().catch(() => ({}));
    if (res.ok && data.ok) {
      const n = (data.cancelled || []).length;
      toast(`已批量取消 ${n} 笔订单，库存已回补`, 'ok');
      loadOrders();
      return;
    }
    /* 整批拦截（G5 口径 #2）：列出失败清单，订单状态与库存不变 */
    const failed = data.failed || [];
    const lines = failed.map((f) =>
      `<li>#${f.orderId}：${esc(FAIL_REASON_TEXT[f.reason] || f.reason || '不可取消')}</li>`).join('');
    $('#ordersCard').insertAdjacentHTML('afterbegin', `
      <div class="block-banner">
        <b>整批未执行。</b>${failed.length} 笔订单存在不可取消项（订单状态与库存均未变化）：
        <ul>${lines}</ul>
        请取消勾选这些订单后重试。
      </div>
    `);
    btn.disabled = false;
  } catch (e) {
    toast(e.message || '批量取消失败', 'err');
    btn.disabled = false;
  }
}

/* ---------- J4-4 发货（A3）与物流更新（L4-3） ---------- */
const shipState = { orderId: null };
const logiState = { orderId: null, shipment: null };

/* 发货弹窗：快递公司从 enums.js 取（顺丰 / 中通 / 圆通，不可自定义）+ 运单号非空 */
function openShipModal(orderId) {
  const o = orderList.items.find((x) => String(x.orderId) === String(orderId));
  shipState.orderId = orderId;
  $('#shipModalTitle').textContent = `发货 · 订单 ${o ? o.orderNo : orderId}`;
  $('#shipCarrier').innerHTML = J4Enum.carrier.order
    .map((k) => `<option value="${k}">${J4Enum.carrier.meta[k].label}</option>`).join('');
  $('#shipTrackingNo').value = '';
  $('#shipError').textContent = '';
  const btn = $('#shipSubmitBtn');
  btn.disabled = false;
  btn.textContent = '确认发货';
  $('#shipModal').classList.add('show');
  $('#shipTrackingNo').focus();
}

async function submitShip() {
  const carrier = $('#shipCarrier').value;
  const trackingNo = $('#shipTrackingNo').value.trim();
  if (!trackingNo) {
    $('#shipError').textContent = '请填写运单号';
    return;
  }
  const btn = $('#shipSubmitBtn');
  btn.disabled = true;
  btn.textContent = '发货中…';
  try {
    await api(`/api/seller/orders/${shipState.orderId}/ship`, {
      method: 'POST', body: { carrier, trackingNo },
    });
    $('#shipModal').classList.remove('show');
    toast('已发货，订单进入「开始发货」并发货事件已交给配送域', 'ok');
    loadOrders();
  } catch (e) {
    $('#shipError').textContent = e.message;
    btn.disabled = false;
    btn.textContent = '确认发货';
  }
}

/* 物流轮询/更新弹窗：四态严格单向，只给「推进到下一状态」按钮，不提供回退 */
async function openLogiModal(orderId) {
  logiState.orderId = orderId;
  $('#logiModalTitle').textContent = '物流信息';
  $('#logiBody').innerHTML = '<div class="empty">加载中…</div>';
  $('#logiModal').classList.add('show');
  await refreshLogi();
}

async function refreshLogi(orderId) {
  const oid = orderId || logiState.orderId;
  try {
    const d = await api(`/api/seller/orders/${oid}/shipment`);
    logiState.shipment = d.shipment;
    renderLogi(d.shipment);
  } catch (e) {
    $('#logiBody').innerHTML = `<div class="empty">${esc(e.message)}</div>`;
  }
}

function renderLogi(s) {
  const box = $('#logiBody');
  if (!s) {
    box.innerHTML = '<div class="empty">暂无物流信息。</div>';
    return;
  }
  if (!s.shipped) {
    box.innerHTML = `<div class="block-banner"><b>待发货。</b>该订单尚未发货，暂无快递公司与轨迹。</div>`;
    return;
  }
  const st = J4Enum.shipmentStatus(s.status);
  const steps = J4Enum.shipment.order.map((k, i) => {
    const cls = i < st.index ? 'done' : (i === st.index ? 'active' : '');
    return `<div class="ship-step ${cls}"><span class="ship-dot"></span><span class="ship-label">${J4Enum.shipment.meta[k].label}</span></div>`;
  }).join('<div class="ship-bar"></div>');
  const tracks = (s.traces || []).slice().reverse().map((t) => `
    <li class="ship-track-item">
      <span class="ship-track-time">${fmtTime(t.changedAt)}</span>
      <span class="ship-track-text">${esc(t.statusLabel || J4Enum.shipmentStatus(t.status).label)}${t.operator ? ' · ' + esc(t.operator) : ''}</span>
    </li>`).join('');
  const canAdvance = !!s.nextStatus;
  box.innerHTML = `
    <div class="as-item-head" style="margin-bottom:12px">
      <span class="order-no">${esc(s.carrierLabel || J4Enum.carrierLabel(s.carrier))}</span>
      <span class="muted">运单号 ${esc(s.trackingNo || '—')}</span>
      <span style="flex:1"></span>
      <span class="order-badge ${st.cls}">${esc(s.statusLabel || st.label)}</span>
    </div>
    <div class="ship-steps">${steps}</div>
    ${tracks ? `<div class="divider"></div><ul class="ship-tracks">${tracks}</ul>` : '<div class="hint">暂无轨迹明细。</div>'}
    <div class="actions" style="margin-top:14px">
      ${canAdvance
        ? `<button type="button" class="btn btn-primary btn-sm" id="logiAdvanceBtn">推进到下一状态：${esc(s.nextStatusLabel || J4Enum.shipmentStatus(s.nextStatus).label)}</button>`
        : '<span class="hint">物流已签收（末态），不能再推进。</span>'}
      ${s.canModifyTrackingNo
        ? '<button type="button" class="btn btn-outline btn-sm" id="logiTrackEditBtn">修改运单号（仅一次）</button>'
        : '<span class="hint">运单号已不可修改（只能修改一次）。</span>'}
    </div>
    <div id="logiTrackEdit" style="display:none;margin-top:10px">
      <div class="form">
        <div>
          <label>新运单号</label>
          <input type="text" id="logiNewTrackingNo" maxlength="40" placeholder="输入新的运单号">
          <div class="hint">运单号只能修改一次，修改后不可再改。</div>
        </div>
        <div class="error" id="logiError"></div>
        <div class="actions" style="margin-top:0">
          <button type="button" class="btn btn-primary btn-sm" id="logiTrackSaveBtn">保存运单号</button>
          <button type="button" class="btn btn-ghost btn-sm" id="logiTrackCancelBtn">取消</button>
        </div>
      </div>
    </div>
  `;
  const adv = $('#logiAdvanceBtn');
  if (adv) adv.addEventListener('click', () => advanceLogi(s.nextStatus, s.nextStatusLabel));
  const edit = $('#logiTrackEditBtn');
  if (edit) edit.addEventListener('click', () => {
    $('#logiTrackEdit').style.display = '';
    $('#logiNewTrackingNo').value = '';
    $('#logiError').textContent = '';
    $('#logiNewTrackingNo').focus();
  });
  const cancelEdit = $('#logiTrackCancelBtn');
  if (cancelEdit) cancelEdit.addEventListener('click', () => { $('#logiTrackEdit').style.display = 'none'; });
  const saveEdit = $('#logiTrackSaveBtn');
  if (saveEdit) saveEdit.addEventListener('click', () => saveTrackingNo(saveEdit));
}

/* 推进物流状态：只推下一态；不可回退、不可跳级（后端同样复检） */
async function advanceLogi(nextStatus, nextLabel) {
  if (!nextStatus) return;
  if (!confirm(`确认把物流状态推进到「${nextLabel || nextStatus}」？物流状态严格单向，不可回退、不可跳级。`)) return;
  const btn = $('#logiAdvanceBtn');
  if (btn) btn.disabled = true;
  try {
    const d = await api(`/api/seller/orders/${logiState.orderId}/shipment/status`, {
      method: 'POST', body: { status: nextStatus },
    });
    logiState.shipment = d.shipment;
    renderLogi(d.shipment);
    toast(`物流状态已更新为「${d.shipment.statusLabel || nextLabel}」`, 'ok');
  } catch (e) {
    if (btn) btn.disabled = false;
    toast(e.message, 'err');
  }
}

async function saveTrackingNo(btn) {
  const trackingNo = $('#logiNewTrackingNo').value.trim();
  if (!trackingNo) {
    $('#logiError').textContent = '运单号不能为空';
    return;
  }
  btn.disabled = true;
  try {
    const d = await api(`/api/seller/orders/${logiState.orderId}/shipment/tracking-no`, {
      method: 'PUT', body: { trackingNo },
    });
    logiState.shipment = d.shipment;
    renderLogi(d.shipment);
    toast('运单号已修改（只能修改一次，之后不可再改）', 'ok');
  } catch (e) {
    btn.disabled = false;
    $('#logiError').textContent = e.message;
  }
}

/* ---------- J4-4 售后受理页：接口（董嘉润 D4-2）已联调 ----------
   GET  /api/seller/aftersales?page=&status=     售后申请列表（每页 10、倒序）
   POST /api/seller/aftersales/{id}/accept        受理登记（状态仍为待处理）
   POST /api/seller/aftersales/{id}/result        {resultType:"RETURN|REFUND|EXCHANGE", result}
   POST /api/seller/aftersales/{id}/reject        {rejectReason} */
const afterSaleList = { page: 1, status: '', items: [], total: 0 };
const AFTER_SALE_META = J4Enum.afterSale.meta;

function renderAfterSaleTab() {
  afterSaleList.page = 1;
  loadAfterSales();
}

async function loadAfterSales() {
  const card = $('#aftersalesCard');
  if (!card) return;
  try {
    const q = `?page=${afterSaleList.page}${afterSaleList.status ? `&status=${encodeURIComponent(afterSaleList.status)}` : ''}`;
    const data = await api('/api/seller/aftersales' + q);
    afterSaleList.page = data.page || 1;
    afterSaleList.total = data.total || 0;
    afterSaleList.items = data.items || [];
    renderAfterSales();
  } catch (e) {
    card.innerHTML = `<h2>售后受理</h2><div class="empty" style="padding:18px">${esc(e.message)}</div>`;
  }
}

function renderAfterSales() {
  const card = $('#aftersalesCard');
  if (!card) return;
  const totalPages = Math.max(Math.ceil(afterSaleList.total / 10), 1);
  const statusOptions = Object.keys(AFTER_SALE_META)
    .map((s) => `<option value="${s}" ${afterSaleList.status === s ? 'selected' : ''}>${AFTER_SALE_META[s].label}</option>`)
    .join('');
  const rows = afterSaleList.items.map((a) => {
    const meta = J4Enum.afterSaleStatus(a.status);
    const pending = a.status === 'PENDING';
    return `<tr>
      <td class="order-no-cell">${esc(a.afterSaleNo || ('售后 #' + a.afterSaleId))}</td>
      <td>${esc(a.orderNo || '—')}<br><span class="muted">订单项 ${esc(a.orderItemId)}</span></td>
      <td>${esc(a.buyerUsername || '—')}</td>
      <td>${esc(a.productName || '—')}</td>
      <td class="as-title-cell">${esc(a.title)}${a.description ? `<div class="muted">${esc(a.description)}</div>` : ''}
        ${Array.isArray(a.imageUrls) && a.imageUrls.length ? `<div class="muted">凭证：${esc(a.imageUrls.join('、'))}</div>` : ''}</td>
      <td><span class="order-badge ${meta.cls}">${esc(meta.label)}</span>${pending && a.accepted ? '<div class="muted">已受理</div>' : ''}</td>
      <td>${a.resultTypeLabel ? `<b>${esc(a.resultTypeLabel)}</b> · ` : ''}${esc(a.result || '—')}</td>
      <td class="ops-cell">
        ${pending ? `
          ${a.accepted ? '<span class="muted">已受理</span>' : `<button class="btn btn-outline btn-sm" data-as-act="accept" data-as-id="${esc(a.afterSaleId)}">受理</button>`}
          <button class="btn btn-primary btn-sm" data-as-act="result" data-as-id="${esc(a.afterSaleId)}">录入结果</button>
          <button class="btn btn-ghost btn-sm" data-as-act="reject" data-as-id="${esc(a.afterSaleId)}">驳回</button>
        ` : '<span class="muted">已处理</span>'}
      </td>
    </tr>`;
  }).join('');
  card.innerHTML = `
    <h2>售后受理 <span class="muted">售后申请列表与处理结果录入</span></h2>
    <div class="order-filter">
      状态筛选
      <select id="asStatusFilter">
        <option value="" ${afterSaleList.status ? '' : 'selected'}>全部</option>
        ${statusOptions}
      </select>
    </div>
    ${afterSaleList.items.length ? `
    <div class="table-scroll">
    <table class="table">
      <thead><tr><th>售后单号</th><th>订单 / 订单项</th><th>买家</th><th>商品</th><th>标题 / 描述 / 凭证</th><th>状态</th><th>处理结果</th><th>操作</th></tr></thead>
      <tbody>${rows}</tbody>
    </table>
    </div>
    ` : `<div class="empty" style="padding:18px">${afterSaleList.status ? '该状态下暂无售后申请' : '还没有售后申请'}</div>`}
    <div class="pager">
      <span>共 ${afterSaleList.total} 条 · 第 ${afterSaleList.page} / ${totalPages} 页</span>
      <button class="btn btn-ghost btn-sm" id="asPrev" ${afterSaleList.page <= 1 ? 'disabled' : ''}>上一页</button>
      <button class="btn btn-ghost btn-sm" id="asNext" ${afterSaleList.page >= totalPages ? 'disabled' : ''}>下一页</button>
    </div>
    <div class="hint" style="margin-top:10px">处理结果类型：退货 / 退款 / 换货。退货回补库存且不自动重新上架；退款按订单项实付金额原路退回（不含运费）；换货无库存和资金动作。处理结果不影响订单状态。</div>
  `;
  const sel = $('#asStatusFilter');
  if (sel) sel.addEventListener('change', () => {
    afterSaleList.status = sel.value;
    afterSaleList.page = 1;
    loadAfterSales();
  });
  const prev = $('#asPrev');
  const next = $('#asNext');
  if (prev) prev.addEventListener('click', () => { afterSaleList.page--; loadAfterSales(); });
  if (next) next.addEventListener('click', () => { afterSaleList.page++; loadAfterSales(); });
  card.querySelectorAll('[data-as-act]').forEach((btn) => btn.addEventListener('click', () => {
    const id = btn.dataset.asId;
    if (btn.dataset.asAct === 'accept') acceptAfterSale(id);
    if (btn.dataset.asAct === 'result') resultAfterSale(id);
    if (btn.dataset.asAct === 'reject') rejectAfterSale(id);
  }));
}

async function acceptAfterSale(id) {
  if (!confirm('确认受理该售后申请？受理后买家不能撤回。')) return;
  try {
    await api(`/api/seller/aftersales/${id}/accept`, { method: 'POST', body: {} });
    toast('已受理售后申请', 'ok');
    loadAfterSales();
  } catch (e) {
    toast(e.message, 'err');
  }
}

/* 录入处理结果弹窗：退货回补库存、退款原路部分退回（不含运费）、换货无库存/资金动作 */
const asModalState = { afterSaleId: null };

function openAsResultModal(id) {
  asModalState.afterSaleId = id;
  const row = afterSaleList.items.find((x) => String(x.afterSaleId) === String(id));
  $('#asResultTitle').textContent = '录入处理结果' + (row && row.afterSaleNo ? ' · ' + row.afterSaleNo : '');
  $('#asResultType').innerHTML = J4Enum.resultType.order
    .map((k) => `<option value="${k}">${J4Enum.resultType.meta[k].label}（${k}）</option>`).join('');
  $('#asResultHint').textContent = J4Enum.resultType.meta.RETURN.hint;
  $('#asResultText').value = '';
  $('#asResultCount').textContent = '0';
  $('#asResultError').textContent = '';
  const btn = $('#asResultSubmitBtn');
  btn.disabled = false;
  btn.textContent = '提交处理结果';
  $('#asResultModal').classList.add('show');
  $('#asResultText').focus();
}

async function submitAsResult() {
  const type = $('#asResultType').value;
  const conclusion = $('#asResultText').value.trim();
  if (!type) { $('#asResultError').textContent = '请选择处理结果类型'; return; }
  if (!conclusion) { $('#asResultError').textContent = '处理结论不能为空'; return; }
  if (conclusion.length > 500) { $('#asResultError').textContent = '处理结论不能超过 500 个字'; return; }
  const btn = $('#asResultSubmitBtn');
  btn.disabled = true;
  btn.textContent = '提交中…';
  try {
    await api(`/api/seller/aftersales/${asModalState.afterSaleId}/result`, {
      method: 'POST',
      body: { resultType: type, result: conclusion },
    });
    $('#asResultModal').classList.remove('show');
    toast('处理结果已录入', 'ok');
    loadAfterSales();
  } catch (e) {
    $('#asResultError').textContent = e.message;
    btn.disabled = false;
    btn.textContent = '提交处理结果';
  }
}

function openAsRejectModal(id) {
  asModalState.afterSaleId = id;
  const row = afterSaleList.items.find((x) => String(x.afterSaleId) === String(id));
  $('#asRejectTitle').textContent = '驳回售后申请' + (row && row.afterSaleNo ? ' · ' + row.afterSaleNo : '');
  $('#asRejectText').value = '';
  $('#asRejectError').textContent = '';
  const btn = $('#asRejectSubmitBtn');
  btn.disabled = false;
  btn.textContent = '确认驳回';
  $('#asRejectModal').classList.add('show');
  $('#asRejectText').focus();
}

async function submitAsReject() {
  const reason = $('#asRejectText').value.trim();
  if (!reason) { $('#asRejectError').textContent = '驳回原因不能为空'; return; }
  if (reason.length > 500) { $('#asRejectError').textContent = '驳回原因不能超过 500 个字'; return; }
  const btn = $('#asRejectSubmitBtn');
  btn.disabled = true;
  btn.textContent = '提交中…';
  try {
    await api(`/api/seller/aftersales/${asModalState.afterSaleId}/reject`, {
      method: 'POST',
      body: { rejectReason: reason },
    });
    $('#asRejectModal').classList.remove('show');
    toast('已驳回售后申请', 'ok');
    loadAfterSales();
  } catch (e) {
    $('#asRejectError').textContent = e.message;
    btn.disabled = false;
    btn.textContent = '确认驳回';
  }
}

function resultAfterSale(id) { openAsResultModal(id); }
function rejectAfterSale(id) { openAsRejectModal(id); }

$('#asResultType').addEventListener('change', () => {
  const k = $('#asResultType').value;
  $('#asResultHint').textContent = J4Enum.afterSaleResultType(k).hint || '';
});
$('#asResultText').addEventListener('input', () => {
  $('#asResultCount').textContent = $('#asResultText').value.length;
});
$('#asResultSubmitBtn').addEventListener('click', submitAsResult);
$('#asRejectSubmitBtn').addEventListener('click', submitAsReject);

/* ---------- Tab 切换 & 事件 ---------- */
const TABS = ['current', 'orders', 'aftersales', 'categories', 'customers', 'history'];
let currentTab = 'current';

function switchTab(name) {
  if (!TABS.includes(name)) return;
  currentTab = name;
  document.querySelectorAll('.tabs button').forEach((x) => x.classList.toggle('active', x.dataset.tab === name));
  TABS.forEach((t) => {
    const el = $('#tab-' + t);
    if (el) el.style.display = t === name ? '' : 'none';
  });
  if (name === 'current') loadProducts(false);
  if (name === 'orders') loadOrders();
  if (name === 'aftersales') renderAfterSaleTab();
  if (name === 'history') loadHistory();
  if (name === 'categories') loadCategoryTree();
  if (name === 'customers') loadCustomers();
}

document.querySelectorAll('.tabs button').forEach((b) =>
  b.addEventListener('click', () => switchTab(b.dataset.tab))
);

$('#loginBtn').addEventListener('click', login);
$('#loginPass').addEventListener('keydown', (e) => e.key === 'Enter' && login());
$('#changePwdLink').addEventListener('click', () => {
  $('#oldPwd').value = '';
  $('#newPwd').value = '';
  $('#newPwd2').value = '';
  $('#pwdError').textContent = '';
  $('#pwdMask').classList.add('show');
});
$('#pwdSubmit').addEventListener('click', changePassword);
$('#shipSubmitBtn').addEventListener('click', submitShip);
$('#shipTrackingNo').addEventListener('keydown', (e) => e.key === 'Enter' && submitShip());
document.querySelectorAll('[data-close]').forEach((btn) =>
  btn.addEventListener('click', () => $('#' + btn.dataset.close).classList.remove('show'))
);
document.querySelectorAll('.modal-mask').forEach((mask) =>
  mask.addEventListener('click', (e) => {
    if (e.target === mask) mask.classList.remove('show');
  })
);

if (token) enterAdmin();
else showLogin();

setInterval(() => {
  if (token && $('#adminBody').style.display !== 'none' && currentTab === 'current') {
    loadProducts(false);
  }
}, 5000);
