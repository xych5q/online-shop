/* ============================================================================
   迭代 4 · 前端公共层（J4-1 / J4-2 / J4-3 / J4-4 共用）
   ----------------------------------------------------------------------------
   用 J4 命名空间而不是散装全局函数：现有每页脚本顶层都有 `const $ = ...`，
   再加载一个声明同名 const 的文件会直接 SyntaxError 白屏。

   对外接口：
     J4.esc / J4.fmtPrice / J4.fmtMoney / J4.fmtTime / J4.daysBetween
     J4.toast(msg, type)
     J4.api(path, opts)          真实接口，非 2xx 抛错（error 文案取后端 {error}）
     J4.load(path, opts)         读接口；仅 ?mock=1 时走演示数据，不因 404 自动回落
     J4.submit(path, opts)       写接口；仅 ?mock=1 时走演示数据，真实模式不假装成功
     J4.requireBuyer(nextPath)   未登录跳登录（演示模式放行）
     J4.param(name) / J4.mockActive()

   ⚠ 2026-12-15 后端已同步最新进度（支付 / 地址 / 物流 / 确认收货均已合入），
     所以删除了「读接口 404 自动回落演示数据」：真实业务 404（如订单不存在）必须
     让用户看到错误，不能悄悄替换成演示数据。演示数据只在显式 ?mock=1 下启用。
   ============================================================================ */
const J4 = (function () {
  const qs = new URLSearchParams(location.search);
  const FORCE_MOCK = qs.get('mock') === '1';
  const NEVER_MOCK = qs.get('mock') === '0';
  let mockActive = false;

  function markMock() {
    if (mockActive) return;
    mockActive = true;
    if (document.getElementById('mockBadge')) return;
    const badge = document.createElement('div');
    badge.id = 'mockBadge';
    badge.className = 'mock-badge';
    badge.title = '本页启用了前端演示数据（static/mock-data.js），不是真实联调结果';
    badge.textContent = '演示数据 · ?mock=1';
    document.body.appendChild(badge);
  }
  if (FORCE_MOCK && !NEVER_MOCK) markMock();

  function mockActiveNow() {
    return mockActive || (FORCE_MOCK && !NEVER_MOCK);
  }

  /* ---------- 基础工具 ---------- */
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
    }[c]));
  }

  function fmtPrice(v) {
    const n = Number(v);
    return Number.isFinite(n) ? n.toFixed(2) : '0.00';
  }

  function fmtMoney(v) {
    return '￥' + fmtPrice(v);
  }

  function fmtTime(v) {
    if (!v) return '—';
    const d = new Date(v);
    if (Number.isNaN(d.getTime())) return esc(v);
    const p = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  }

  /* 相差天数（正数=已过去）。售后窗口判定用 */
  function daysBetween(from, to) {
    const a = new Date(from);
    const b = new Date(to || Date.now());
    if (Number.isNaN(a.getTime()) || Number.isNaN(b.getTime())) return 0;
    return Math.floor((b.getTime() - a.getTime()) / 86400000);
  }

  function toast(msg, type) {
    let t = document.getElementById('toast');
    if (!t) {
      t = document.createElement('div');
      t.id = 'toast';
      t.className = 'toast';
      document.body.appendChild(t);
    }
    t.textContent = msg;
    t.className = 'toast show ' + (type || '');
    clearTimeout(t._timer);
    t._timer = setTimeout(() => (t.className = 'toast'), 2600);
  }

  function param(name) {
    return qs.get(name) || '';
  }

  /* ---------- 请求封装 ---------- */
  function headersFor(hasBody) {
    const h = {};
    const tk = (typeof buyerToken === 'function') ? buyerToken() : (localStorage.getItem('buyer_token') || '');
    if (tk) h['X-Token'] = tk;
    if (hasBody) h['Content-Type'] = 'application/json';
    return h;
  }

  async function api(path, opts) {
    const o = opts || {};
    const res = await fetch(path, {
      headers: headersFor(!!o.body),
      method: o.method || 'GET',
      body: o.body ? JSON.stringify(o.body) : undefined,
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

  /* 读接口：仅显式演示模式走演示数据；真实模式错误照抛，由页面提示 */
  async function load(path, opts) {
    if (mockActiveNow()) {
      const d = J4Mock.resolve((opts && opts.method) || 'GET', path, opts && opts.body);
      if (d !== undefined) return d;
    }
    return api(path, opts);
  }

  /* 写接口：演示模式下可演示，真实模式不假装成功 */
  async function submit(path, opts) {
    const o = opts || { method: 'POST' };
    if (mockActiveNow()) {
      const d = J4Mock.resolve(o.method || 'POST', path, o.body);
      if (d !== undefined) return d;
    }
    return api(path, o);
  }

  /* 未登录拦截：演示模式放行，方便无账号时看页面 */
  function requireBuyer(nextPath) {
    if (mockActiveNow()) return true;
    if (typeof buyerToken === 'function' && buyerToken()) return true;
    location.href = '/login.html?next=' + encodeURIComponent(nextPath || location.pathname + location.search);
    return false;
  }

  /* ---------- 个性化定价（展示口径，对齐后端 OrderPricingService / Money 四舍五入） ----------
     仅用于结算页预估、支付页与订单页的优惠拆分展示；最终金额一律以订单接口返回为准。
     规则：商品金额 → 会员折扣（只作用于商品金额）→ 新客首单立减 10（不超过折后商品金额）
          → 运费按折前商品金额判定（满 100 免、未满 8）；实付 = 商品 − 会员折扣 − 首单 + 运费。
     生日礼遇后端当前恒传 null（Buyer 无生日字段），前端不展示。 */
  function pricingConfig() {
    const e = (typeof J4Enum !== 'undefined' && J4Enum.pricing) || {};
    return {
      freeShippingThreshold: Number(e.freeShippingThreshold != null ? e.freeShippingThreshold : 100),
      shippingFee: Number(e.shippingFee != null ? e.shippingFee : 8),
      firstOrderDiscount: Number(e.firstOrderDiscount != null ? e.firstOrderDiscount : 10),
    };
  }

  function toCents(v) { return Math.round(Number(v || 0) * 100); }
  function fromCents(c) { return Math.round(c) / 100; }

  /* 商品金额：订单/结算明细逐行 单价 × 数量 求和（按分计算，避免浮点误差） */
  function itemsGoodsAmount(items) {
    let c = 0;
    (items || []).forEach((it) => {
      c += toCents(it.unitPrice) * Math.round(Number(it.quantity || 0));
    });
    return fromCents(c);
  }

  /* 按规则计算金额明细：opts = { memberLevel, firstOrder } */
  function quotePricing(goodsAmount, opts) {
    const o = opts || {};
    const cfg = pricingConfig();
    const goodsC = toCents(goodsAmount);
    const lv = (typeof J4Enum !== 'undefined') ? J4Enum.memberLevel(o.memberLevel || 'REGULAR') : { discount: 1, label: '普通客户' };
    const rate = Number(lv.discount) || 1;
    /* 后端：goods.multiply(rate) 先四舍五入到分，再相减得会员折扣 */
    const afterMemberC = rate >= 1 ? goodsC : Math.round(goodsC * rate);
    const memberDiscountC = goodsC - afterMemberC;
    const firstC = o.firstOrder ? Math.min(toCents(cfg.firstOrderDiscount), afterMemberC) : 0;
    const shippingC = goodsC >= toCents(cfg.freeShippingThreshold) ? 0 : toCents(cfg.shippingFee);
    const totalDiscountC = memberDiscountC + firstC;
    const payableC = afterMemberC - firstC + shippingC;
    return {
      goodsAmount: fromCents(goodsC),
      memberDiscount: fromCents(memberDiscountC),
      firstOrderDiscount: fromCents(firstC),
      shippingFee: fromCents(shippingC),
      totalDiscount: fromCents(totalDiscountC),
      payable: fromCents(payableC),
      freeShipping: shippingC === 0,
      memberLevel: lv,
      firstOrder: !!o.firstOrder,
    };
  }

  /* 订单行优惠拆分：先按当前会员等级/是否首单推算，再与后端 discountAmount、shippingFee 对账；
     对不上（例如下单时等级与现在不同、历史数据）则 matched=false，调用方退化为只显示「优惠合计」。 */
  function orderBreakdown(order, opts) {
    const goods = itemsGoodsAmount((order && order.items) || []);
    const q = quotePricing(goods, opts);
    const d = Number(order && order.discountAmount != null ? order.discountAmount : 0);
    const s = Number(order && order.shippingFee != null ? order.shippingFee : q.shippingFee);
    const near = (a, b) => Math.abs(Number(a) - Number(b)) < 0.005;
    const matched = near(q.totalDiscount, d) && near(q.shippingFee, s);
    return Object.assign({ matched, goodsAmount: goods, backendDiscount: d, backendShipping: s }, q);
  }

  return {
    esc, fmtPrice, fmtMoney, fmtTime, daysBetween, toast,
    api, load, submit, requireBuyer, param, mockActive: mockActiveNow,
    pricingConfig, itemsGoodsAmount, quotePricing, orderBreakdown,
  };
})();
