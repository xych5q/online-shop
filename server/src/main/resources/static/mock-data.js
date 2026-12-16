/* ============================================================================
   迭代 4 · 前端演示数据（仅前端，不涉及任何后端代码）
   ----------------------------------------------------------------------------
   用途：
     1. 售后接口（董嘉润 D4-2）已在本分支实现，售后申请与历史页在 ?mock=1 下
        仍可把「按订单项发起 → 字数/图片/超期校验 → 历史三态」整条交互演示通；
     2. J4-5 录屏与 J4-6 走查时，用来区分「前端写错了」与「演示数据本身如此」。

   纪律：
     - 仅显式 ?mock=1 启用（common.js 不再因 404 自动回落演示数据），
       页面会挂「演示数据 · ?mock=1」标记，不冒充真实联调结果；
     - 返回结构对齐 2026-12-15 同步后的后端接口（字段名、枚举名一致），
       接口到位后不加 ?mock=1 就走真实后端；
     - 本文件不参与生产路径，后端齐全后可删引用。
   ============================================================================ */
const J4Mock = (function () {
  const iso = (daysAgo, hh, mm) => {
    const d = new Date();
    d.setDate(d.getDate() - daysAgo);
    d.setHours(hh == null ? 10 : hh, mm == null ? 0 : mm, 0, 0);
    const p = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}:00`;
  };

  /* 演示账号：金卡客户（售后期 30 天） */
  const buyer = { buyerId: 9001, username: 'demo_buyer', memberLevel: 'GOLD' };

  /* 订单：覆盖 待支付 / 已支付 / 开始发货 / 交易完成 / 已取消 */
  const orders = [
    {
      orderId: 9001,
      orderNo: 'SO20261215001',
      buyerUsername: 'demo_buyer',
      status: 'PENDING_PAYMENT',
      totalAmount: 133.2,
      shippingFee: 0,
      discountAmount: 14.8,
      createdAt: iso(0, 9, 20),
      items: [
        { orderItemId: 501, productId: 11, productName: '手冲咖啡壶 600ml', unitPrice: 148.0, quantity: 1 },
      ],
    },
    {
      orderId: 9006,
      orderNo: 'SO20261214006',
      buyerUsername: 'demo_buyer',
      status: 'PAID',
      totalAmount: 108.0,
      shippingFee: 0,
      discountAmount: 12.0,
      createdAt: iso(1, 15, 0),
      items: [
        { orderItemId: 508, productId: 17, productName: '粗陶马克杯（米白）', unitPrice: 120.0, quantity: 1 },
      ],
    },
    {
      orderId: 9002,
      orderNo: 'SO20261213002',
      buyerUsername: 'demo_buyer',
      status: 'SHIPPING',
      totalAmount: 253.26,
      shippingFee: 0,
      discountAmount: 28.14,
      createdAt: iso(2, 14, 5),
      items: [
        { orderItemId: 502, productId: 12, productName: '原木收纳托盘', unitPrice: 129.0, quantity: 1 },
        { orderItemId: 503, productId: 13, productName: '棉麻桌旗', unitPrice: 89.0, quantity: 1 },
        { orderItemId: 504, productId: 14, productName: '香薰蜡烛（雪松）', unitPrice: 63.4, quantity: 1 },
      ],
    },
    {
      orderId: 9003,
      orderNo: 'SO20261201003',
      buyerUsername: 'demo_buyer',
      status: 'COMPLETED',
      totalAmount: 87.2,
      shippingFee: 8.0,
      discountAmount: 8.8,
      createdAt: iso(12, 11, 30),
      completedAt: iso(6, 16, 40),
      items: [
        { orderItemId: 505, productId: 15, productName: '亚麻餐垫（两片装）', unitPrice: 88.0, quantity: 1 },
      ],
    },
    {
      orderId: 9004,
      orderNo: 'SO20261125004',
      buyerUsername: 'demo_buyer',
      status: 'COMPLETED',
      totalAmount: 189.0,
      shippingFee: 0,
      discountAmount: 21.0,
      createdAt: iso(38, 20, 10),
      completedAt: iso(32, 9, 0),
      items: [
        { orderItemId: 506, productId: 16, productName: '陶瓷马克杯（雾灰）', unitPrice: 105.0, quantity: 2 },
      ],
    },
    {
      orderId: 9005,
      orderNo: 'SO20261120005',
      buyerUsername: 'demo_buyer',
      status: 'CANCELLED',
      totalAmount: 133.2,
      shippingFee: 0,
      discountAmount: 14.8,
      createdAt: iso(23, 8, 45),
      items: [
        { orderItemId: 507, productId: 11, productName: '手冲咖啡壶 600ml', unitPrice: 148.0, quantity: 1 },
      ],
    },
  ];

  /* 收货地址：对齐 AddressBookService.toView 的字段（id / receiver / ... / defaultAddress / fullText） */
  let addresses = [
    {
      id: 601,
      receiver: '嵇宇锋',
      phone: '13800001234',
      province: '浙江省',
      city: '杭州市',
      detail: '西湖区文三路 90 号 3 幢 502',
      tag: '家',
      defaultAddress: true,
      fullText: '浙江省杭州市西湖区文三路 90 号 3 幢 502',
    },
    {
      id: 602,
      receiver: '嵇宇锋（公司）',
      phone: '13900005678',
      province: '浙江省',
      city: '杭州市',
      detail: '滨江区网商路 699 号 A 座 12 层',
      tag: '公司',
      defaultAddress: false,
      fullText: '浙江省杭州市滨江区网商路 699 号 A 座 12 层',
    },
  ];
  let nextAddressId = 603;

  /* 售后单：待处理（未受理，可撤回）/ 已完成 各一条，字段对齐 AfterSaleService.toJson */
  let afterSales = [
    {
      afterSaleId: 701,
      afterSaleNo: 'AS20261207001',
      orderId: 9003,
      orderItemId: 505,
      productName: '亚麻餐垫（两片装）',
      title: '收到的餐垫有一处抽丝',
      description: '拆开包装后发现边缘有约 3cm 抽丝，附照片一张，希望换货。',
      imageUrls: [],
      status: 'PENDING',
      statusLabel: '待处理',
      accepted: false,
      acceptedAt: null,
      resultType: null,
      resultTypeLabel: null,
      createdAt: iso(5, 15, 12),
      result: '',
    },
    {
      afterSaleId: 702,
      afterSaleNo: 'AS20261202002',
      orderId: 9004,
      orderItemId: 506,
      productName: '陶瓷马克杯（雾灰）',
      title: '杯口有磕碰缺口',
      description: '两只杯子中有一只杯口破损，已拍照留证。',
      imageUrls: [],
      status: 'COMPLETED',
      statusLabel: '已完成',
      accepted: true,
      acceptedAt: iso(9, 10, 0),
      resultType: 'EXCHANGE',
      resultTypeLabel: '换货',
      createdAt: iso(10, 9, 30),
      result: '已确认破损，同意补发一只，商家已发货。',
    },
  ];
  let nextAfterSaleId = 703;

  /* 物流视图：对齐 ShipmentView.toMap() 字段 */
  const shipments = {
    9002: {
      shipped: true,
      orderId: 9002,
      orderNo: 'SO20261213002',
      carrier: 'SF',
      carrierLabel: '顺丰',
      trackingNo: 'SF1234567890123',
      status: 'IN_TRANSIT',
      statusLabel: '运输中',
      canModifyTrackingNo: true,
      nextStatus: 'OUT_FOR_DELIVERY',
      nextStatusLabel: '派送中',
      createdAt: iso(1, 10, 5),
      updatedAt: iso(1, 18, 40),
      traces: [
        { status: 'PICKED', statusLabel: '已揽收', changedAt: iso(1, 10, 5), operator: 'SELLER' },
        { status: 'IN_TRANSIT', statusLabel: '运输中', changedAt: iso(1, 18, 40), operator: 'SELLER' },
      ],
    },
    9003: {
      shipped: true,
      orderId: 9003,
      orderNo: 'SO20261201003',
      carrier: 'ZHONGTO',
      carrierLabel: '中通',
      trackingNo: 'ZTO7788990011',
      status: 'DELIVERED',
      statusLabel: '已签收',
      canModifyTrackingNo: false,
      nextStatus: null,
      nextStatusLabel: null,
      createdAt: iso(9, 9, 10),
      updatedAt: iso(6, 16, 40),
      traces: [
        { status: 'PICKED', statusLabel: '已揽收', changedAt: iso(9, 9, 10), operator: 'SELLER' },
        { status: 'IN_TRANSIT', statusLabel: '运输中', changedAt: iso(8, 20, 0), operator: 'SELLER' },
        { status: 'OUT_FOR_DELIVERY', statusLabel: '派送中', changedAt: iso(6, 8, 30), operator: 'SELLER' },
        { status: 'DELIVERED', statusLabel: '已签收', changedAt: iso(6, 16, 40), operator: 'SELLER' },
      ],
    },
    9004: {
      shipped: true,
      orderId: 9004,
      orderNo: 'SO20261125004',
      carrier: 'YUANTO',
      carrierLabel: '圆通',
      trackingNo: 'YT4455667788',
      status: 'DELIVERED',
      statusLabel: '已签收',
      canModifyTrackingNo: false,
      nextStatus: null,
      nextStatusLabel: null,
      createdAt: iso(35, 9, 10),
      updatedAt: iso(32, 9, 0),
      traces: [
        { status: 'PICKED', statusLabel: '已揽收', changedAt: iso(35, 9, 10), operator: 'SELLER' },
        { status: 'DELIVERED', statusLabel: '已签收', changedAt: iso(32, 9, 0), operator: 'SELLER' },
      ],
    },
  };

  const unshipped = (o) => ({
    shipped: false, orderId: o.orderId, orderNo: o.orderNo,
    carrier: null, carrierLabel: null, trackingNo: null,
    status: 'PENDING_SHIPMENT', statusLabel: '待发货',
    canModifyTrackingNo: false, nextStatus: null, nextStatusLabel: null,
    createdAt: null, updatedAt: null, traces: [],
  });

  const CARRIER_LABEL = { SF: '顺丰', ZHONGTO: '中通', YUANTO: '圆通' };
  const SHIP_META = {
    PICKED: { step: 0, label: '已揽收', next: 'IN_TRANSIT' },
    IN_TRANSIT: { step: 1, label: '运输中', next: 'OUT_FOR_DELIVERY' },
    OUT_FOR_DELIVERY: { step: 2, label: '派送中', next: 'DELIVERED' },
    DELIVERED: { step: 3, label: '已签收', next: null },
  };

  const json = (o) => JSON.parse(JSON.stringify(o));
  const money = (n) => Math.round(n * 100) / 100;

  /* 按 method + path 匹配；不认识的返回 undefined，让调用方按真实错误处理 */
  function resolve(method, path, body) {
    const m = (method || 'GET').toUpperCase();
    const [p] = String(path).split('?');
    const page = Number((String(path).match(/[?&]page=(\d+)/) || [])[1] || 1);

    if (m === 'GET' && p === '/api/buyers/me') return { ok: true, buyer: json(buyer) };

    /* ---------- 订单 ---------- */
    if (m === 'GET' && p === '/api/orders/my') {
      const all = json(orders).sort((a, b) => String(b.createdAt).localeCompare(String(a.createdAt)));
      const size = 10;
      const totalPages = Math.max(1, Math.ceil(all.length / size));
      const cur = Math.min(Math.max(page, 1), totalPages);
      const items = all.slice((cur - 1) * size, cur * size);
      return { ok: true, page: cur, totalPages, pageSize: size, total: all.length, items, memberLevel: buyer.memberLevel };
    }
    let mt = p.match(/^\/api\/orders\/(\d+)\/pay$/);
    if (m === 'POST' && mt) {
      const o = orders.find((x) => String(x.orderId) === mt[1]);
      if (!o) return undefined;
      const channel = (body && body.channel) || 'ALIPAY';
      if (body && body.simulateFailure) {
        return { ok: false, error: 'PAYMENT_FAILED', reason: 'MOCK_PAYMENT_FAILED', status: o.status };
      }
      o.status = 'PAID';
      return {
        ok: true, orderId: o.orderId, status: 'PAID',
        payment: {
          channel,
          serialNo: 'MOCK-' + channel + '-' + Date.now(),
          paidAt: iso(0, 10, 0),
          amount: o.totalAmount,
        },
      };
    }
    mt = p.match(/^\/api\/orders\/(\d+)\/cancel$/);
    if (m === 'POST' && mt) {
      const o = orders.find((x) => String(x.orderId) === mt[1]);
      if (!o) return { ok: false, error: '订单不存在' };
      if (!['PLACED', 'PENDING_PAYMENT', 'PAID', 'CONFIRMED', 'PREPARED'].includes(o.status)) {
        return { ok: false, error: o.status === 'COMPLETED' ? '交易已完成，不可取消' : '开始发货后买家不可取消' };
      }
      o.status = 'CANCELLED';
      return { ok: true, orderId: o.orderId, status: 'CANCELLED' };
    }
    mt = p.match(/^\/api\/orders\/(\d+)\/confirm-receipt$/);
    if (m === 'POST' && mt) {
      const o = orders.find((x) => String(x.orderId) === mt[1]);
      if (!o) return { ok: false, error: '订单不存在' };
      if (o.status !== 'SHIPPING') return { ok: false, error: '仅开始发货订单可确认收货' };
      o.status = 'COMPLETED';
      o.completedAt = iso(0, 12, 0);
      return { ok: true, orderId: o.orderId, status: 'COMPLETED' };
    }

    /* ---------- 物流 ---------- */
    mt = p.match(/^\/api\/orders\/(\d+)\/shipment$/);
    if (m === 'GET' && mt) {
      const o = orders.find((x) => String(x.orderId) === mt[1]);
      if (!o) return { ok: false, error: '订单不存在' };
      const s = shipments[mt[1]];
      return { ok: true, shipment: json(s || unshipped(o)) };
    }
    mt = p.match(/^\/api\/seller\/orders\/(\d+)\/shipment$/);
    if (m === 'GET' && mt) {
      const o = orders.find((x) => String(x.orderId) === mt[1]);
      if (!o) return { ok: false, error: '订单不存在' };
      return { ok: true, shipment: json(shipments[mt[1]] || unshipped(o)) };
    }
    mt = p.match(/^\/api\/seller\/orders\/(\d+)\/shipment\/status$/);
    if (m === 'POST' && mt) {
      const s = shipments[mt[1]];
      if (!s) return { ok: false, error: '该订单尚未发货' };
      const meta = SHIP_META[s.status];
      if (!meta || !meta.next || meta.next !== (body && body.status)) {
        return { ok: false, error: '物流状态只能推进到下一状态，已签收为末态' };
      }
      s.status = meta.next;
      s.statusLabel = SHIP_META[meta.next].label;
      s.nextStatus = SHIP_META[meta.next].next;
      s.nextStatusLabel = SHIP_META[meta.next].next ? SHIP_META[SHIP_META[meta.next].next].label : null;
      s.updatedAt = iso(0, 12, 0);
      s.traces.push({ status: s.status, statusLabel: s.statusLabel, changedAt: s.updatedAt, operator: 'SELLER' });
      return { ok: true, shipment: json(s) };
    }
    mt = p.match(/^\/api\/seller\/orders\/(\d+)\/shipment\/tracking-no$/);
    if (m === 'PUT' && mt) {
      const s = shipments[mt[1]];
      if (!s) return { ok: false, error: '该订单尚未发货' };
      if (!s.canModifyTrackingNo) return { ok: false, error: '运单号只能修改一次' };
      const no = String((body && body.trackingNo) || '').trim();
      if (!no) return { ok: false, error: '运单号不能为空' };
      s.trackingNo = no;
      s.canModifyTrackingNo = false;
      s.updatedAt = iso(0, 12, 0);
      return { ok: true, shipment: json(s) };
    }
    mt = p.match(/^\/api\/seller\/orders\/(\d+)\/ship$/);
    if (m === 'POST' && mt) {
      const o = orders.find((x) => String(x.orderId) === mt[1]);
      if (!o) return { ok: false, error: '订单不存在' };
      if (o.status !== 'PREPARED') return { ok: false, error: '仅备货完成订单可发货' };
      const carrier = (body && body.carrier) || '';
      const trackingNo = String((body && body.trackingNo) || '').trim();
      if (!CARRIER_LABEL[carrier]) return { ok: false, error: '不支持的快递公司，仅支持顺丰、中通、圆通' };
      if (!trackingNo) return { ok: false, error: '运单号不能为空' };
      o.status = 'SHIPPING';
      shipments[mt[1]] = {
        shipped: true, orderId: o.orderId, orderNo: o.orderNo,
        carrier, carrierLabel: CARRIER_LABEL[carrier], trackingNo,
        status: 'PICKED', statusLabel: '已揽收', canModifyTrackingNo: true,
        nextStatus: 'IN_TRANSIT', nextStatusLabel: '运输中',
        createdAt: iso(0, 12, 0), updatedAt: iso(0, 12, 0),
        traces: [{ status: 'PICKED', statusLabel: '已揽收', changedAt: iso(0, 12, 0), operator: 'SELLER' }],
      };
      return { ok: true, orderId: o.orderId, status: 'SHIPPING', event: 'OrderShippedEvent', carrier, trackingNo };
    }

    /* ---------- 收货地址簿 ---------- */
    if (p === '/api/addresses') {
      if (m === 'GET') return { ok: true, total: addresses.length, max: 10, items: json(addresses) };
      if (m === 'POST') {
        if (addresses.length >= 10) return { ok: false, error: '最多保存 10 个收货地址' };
        const b = body || {};
        if (!b.receiver || !b.phone || !b.province || !b.city || !b.detail) {
          return { ok: false, error: '请完整填写收货人、电话、省、市、详细地址' };
        }
        const first = addresses.length === 0;
        const wantDefault = first || String(b.defaultAddress) === 'true';
        if (wantDefault) addresses.forEach((x) => { x.defaultAddress = false; });
        const item = {
          id: nextAddressId++,
          receiver: String(b.receiver).trim(),
          phone: String(b.phone).trim(),
          province: String(b.province).trim(),
          city: String(b.city).trim(),
          detail: String(b.detail).trim(),
          tag: b.tag ? String(b.tag).trim() : null,
          defaultAddress: wantDefault,
        };
        item.fullText = `${item.province}${item.city}${item.detail}`;
        addresses.push(item);
        return { ok: true, address: json(item) };
      }
    }
    const addrDef = p.match(/^\/api\/addresses\/(\d+)\/default$/);
    if (m === 'POST' && addrDef) {
      const hit = addresses.find((x) => String(x.id) === addrDef[1]);
      if (!hit) return { ok: false, error: '地址不存在' };
      addresses.forEach((x) => { x.defaultAddress = String(x.id) === addrDef[1]; });
      return { ok: true, address: json(hit) };
    }
    mt = p.match(/^\/api\/addresses\/(\d+)$/);
    if (mt) {
      const idx = addresses.findIndex((x) => String(x.id) === mt[1]);
      if (idx < 0) return { ok: false, error: '地址不存在' };
      if (m === 'PUT') {
        const b = body || {};
        const cur = addresses[idx];
        addresses[idx] = Object.assign({}, cur, {
          receiver: b.receiver != null ? String(b.receiver).trim() : cur.receiver,
          phone: b.phone != null ? String(b.phone).trim() : cur.phone,
          province: b.province != null ? String(b.province).trim() : cur.province,
          city: b.city != null ? String(b.city).trim() : cur.city,
          detail: b.detail != null ? String(b.detail).trim() : cur.detail,
          tag: b.tag != null ? (String(b.tag).trim() || null) : cur.tag,
        });
        addresses[idx].fullText = `${addresses[idx].province}${addresses[idx].city}${addresses[idx].detail}`;
        return { ok: true, address: json(addresses[idx]) };
      }
      if (m === 'DELETE') {
        if (addresses.length <= 1) return { ok: false, error: '至少保留一个收货地址，最后一个不能删除' };
        if (addresses[idx].defaultAddress) return { ok: false, error: '删除默认地址前请先把其它地址设为默认' };
        addresses.splice(idx, 1);
        return { ok: true, id: Number(mt[1]), total: addresses.length };
      }
    }

    /* ---------- 售后（D4-2 已实现，此分支为 ?mock=1 演示数据） ---------- */
    if (p === '/api/aftersales/my') {
      const items = json(afterSales).sort((a, b) => String(b.createdAt).localeCompare(String(a.createdAt)));
      return { ok: true, page, pageSize: 10, total: items.length, items, memberLevel: buyer.memberLevel };
    }
    if (m === 'POST' && /^\/api\/aftersales\/\d+\/withdraw$/.test(p)) {
      const id = Number(p.split('/')[3]);
      const idx = afterSales.findIndex((a) => a.afterSaleId === id);
      if (idx < 0) return { ok: false, error: '售后申请不存在' };
      if (afterSales[idx].status !== 'PENDING') return { ok: false, error: '当前售后申请不可撤回' };
      if (afterSales[idx].accepted) return { ok: false, error: '已受理的售后申请不可撤回' };
      afterSales.splice(idx, 1);
      return { ok: true, afterSaleId: id };
    }
    if (m === 'POST' && p === '/api/aftersales') {
      const b = body || {};
      const item = {
        afterSaleId: nextAfterSaleId,
        afterSaleNo: 'AS' + new Date().toISOString().slice(0, 10).replace(/-/g, '') + String(nextAfterSaleId++).slice(-3),
        orderId: b.orderId || null,
        orderItemId: b.orderItemId || null,
        productName: b.productName || '',
        title: b.title || '',
        description: b.description || '',
        imageUrls: b.imageUrls || [],
        status: 'PENDING',
        statusLabel: '待处理',
        accepted: false,
        acceptedAt: null,
        resultType: null,
        resultTypeLabel: null,
        createdAt: iso(0, 11, 0),
        result: '',
      };
      afterSales.push(item);
      return { ok: true, afterSale: json(item) };
    }

    return undefined;
  }

  return { resolve, buyer: json(buyer) };
})();
