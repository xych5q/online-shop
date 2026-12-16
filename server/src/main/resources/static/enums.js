/* ============================================================================
   迭代 4 · 前端枚举单一源（J4-1 / J4-2 / J4-3 / J4-4 共用）
   ----------------------------------------------------------------------------
   后端已合入 develop 的领域值对象（2026-12-15 同步最新进度后核对）：
     - Order.Status            8 值：PLACED / PENDING_PAYMENT / PAID / CONFIRMED /
                               PREPARED / SHIPPING / COMPLETED / CANCELLED（终态）
     - PaymentMethod           3 值：BANK_CARD / ALIPAY / WECHAT
     - Carrier                 3 值：SF / ZHONGTO / YUANTO
     - ShipmentStatus          4 值：PICKED / IN_TRANSIT / OUT_FOR_DELIVERY / DELIVERED
     - MemberLevel.Level       3 值：REGULAR / SILVER / GOLD
   售后三态（董嘉润 D4-2）：PENDING / COMPLETED / REJECTED（待处理 / 已完成 / 已驳回）。
   页面一律经 J4Enum.xxx() 取值，枚举改名只改本文件一处，不让页面白屏。
   ============================================================================ */
const J4Enum = {
  /* ---------------- 支付渠道（FR-P2：进入支付页才选） ---------------- */
  payment: {
    order: ['BANK_CARD', 'ALIPAY', 'WECHAT'],
    meta: {
      BANK_CARD: { label: '银行卡与信用卡', hint: '演示占位，不提交真实卡号' },
      ALIPAY: { label: '支付宝', hint: '扫码或跳转支付宝完成支付' },
      WECHAT: { label: '微信', hint: '扫码或跳转微信完成支付' },
    },
  },

  /* ---------------- 快递公司（FR-L3：顺丰 / 中通 / 圆通，不可自定义） ---------------- */
  carrier: {
    order: ['SF', 'ZHONGTO', 'YUANTO'],
    meta: {
      SF: { label: '顺丰' },
      ZHONGTO: { label: '中通' },
      YUANTO: { label: '圆通' },
    },
  },

  /* ---------------- 订单 7 业务态 + 已取消终态（订单状态机 v4） ----------------
     actions 决定订单卡片上出现哪些按钮，改口径只改这里：
       pay       去支付（仅待支付）
       cancel    取消订单（前五态；已支付私取消原路退款）
       receipt   确认收货（仅开始发货）
       logistics 查看物流（未发货显示待发货）
       aftersale 申请售后（仅交易完成） */
  order: {
    order: ['PLACED', 'PENDING_PAYMENT', 'PAID', 'CONFIRMED', 'PREPARED', 'SHIPPING', 'COMPLETED', 'CANCELLED'],
    meta: {
      PLACED: { label: '客户下单', cls: 'st-placed', actions: ['cancel'], note: '系统即将进入待支付' },
      PENDING_PAYMENT: { label: '待支付', cls: 'st-pending', actions: ['pay', 'cancel'], note: '支付成功前可换渠道、失败可重试' },
      PAID: { label: '已支付', cls: 'st-paid', actions: ['cancel', 'logistics'], note: '等待商家确认；取消将原路退款' },
      CONFIRMED: { label: '商家确认', cls: 'st-confirmed', actions: ['cancel', 'logistics'], note: '商家已接单；取消将原路退款' },
      PREPARED: { label: '备货完成', cls: 'st-prepared', actions: ['cancel', 'logistics'], note: '等待商家发货；取消将原路退款' },
      SHIPPING: { label: '开始发货', cls: 'st-shipping', actions: ['receipt', 'logistics'], note: '已发货，不可取消，收货后请确认收货' },
      COMPLETED: { label: '交易完成', cls: 'st-completed', actions: ['aftersale', 'logistics'], note: '可申请售后' },
      CANCELLED: { label: '已取消', cls: 'st-cancelled', actions: [], note: '该订单已取消' },
    },
  },

  /* ---------------- 物流四态（严格单向，前端不提供回退按钮） ---------------- */
  shipment: {
    order: ['PICKED', 'IN_TRANSIT', 'OUT_FOR_DELIVERY', 'DELIVERED'],
    meta: {
      PICKED: { label: '已揽收', cls: 'sp-collected' },
      IN_TRANSIT: { label: '运输中', cls: 'sp-transit' },
      OUT_FOR_DELIVERY: { label: '派送中', cls: 'sp-delivering' },
      DELIVERED: { label: '已签收', cls: 'sp-delivered' },
    },
  },

  /* ---------------- 会员三档（售后期 14 / 14 / 30 天，折扣 1.00 / 0.95 / 0.90） ----------------
     前端只读后端返回的等级与折扣，不按累计消费金额自己算档位；
     minSpent 与后端 MemberLevel.fromTotalSpent 一致（营业额门槛 1000 / 5000），仅用于卖家客户页展示 */
  member: {
    order: ['REGULAR', 'SILVER', 'GOLD'],
    meta: {
      REGULAR: { label: '普通客户', discount: 1.0, afterSaleDays: 14, minSpent: 0 },
      SILVER: { label: '银卡客户', discount: 0.95, afterSaleDays: 14, minSpent: 1000 },
      GOLD: { label: '金卡客户', discount: 0.9, afterSaleDays: 30, minSpent: 5000 },
    },
  },

  /* ---------------- 个性化定价规则（与后端 PricingConfiguration 默认值一致） ----------------
     满 freeShippingThreshold 免运费，未满收 shippingFee；新客首单立减 firstOrderDiscount；
     仅用于页面「预计/明细」展示，最终金额仍以订单接口返回为准 */
  pricing: {
    freeShippingThreshold: 100,
    shippingFee: 8,
    firstOrderDiscount: 10,
  },

  /* ---------------- 售后三态（D4-2：待处理 / 已完成 / 已驳回） ---------------- */
  afterSale: {
    order: ['PENDING', 'COMPLETED', 'REJECTED'],
    meta: {
      PENDING: { label: '待处理', cls: 'as-pending' },
      COMPLETED: { label: '已完成', cls: 'as-approved' },
      REJECTED: { label: '已驳回', cls: 'as-rejected' },
    },
  },

  /* ---------------- 商家处理结果类型（FR-A4：退货 / 退款 / 换货） ----------------
     对应后端 AfterSaleResultType；不存在「仅退款不退货」 */
  resultType: {
    order: ['RETURN', 'REFUND', 'EXCHANGE'],
    meta: {
      RETURN: { label: '退货', hint: '退货：回补库存，但不自动重新上架；订单状态不变。' },
      REFUND: { label: '退款', hint: '退款：按订单项实付金额原路部分退回，运费不参与退款；不回补库存。' },
      EXCHANGE: { label: '换货', hint: '换货：无库存与资金动作；订单状态不变。' },
    },
  },

  /* ---------------- 取值函数（带兜底，未知值原样显示不猜动作） ---------------- */

  orderStatus(value) {
    const v = String(value || '');
    if (this.order.meta[v]) return Object.assign({ key: v, known: true }, this.order.meta[v]);
    return { key: v, known: false, label: v || '未知状态', cls: 'st-placed', actions: [], note: '' };
  },

  paymentMethod(value) {
    const v = String(value || '');
    if (this.payment.meta[v]) return Object.assign({ key: v, known: true }, this.payment.meta[v]);
    const up = v.toUpperCase();
    if (/ALIPAY|ALI/.test(up)) return Object.assign({ key: v, known: false }, this.payment.meta.ALIPAY);
    if (/WECHAT|WEIXIN|WX/.test(up)) return Object.assign({ key: v, known: false }, this.payment.meta.WECHAT);
    if (/CARD|BANK|UNION/.test(up)) return Object.assign({ key: v, known: false }, this.payment.meta.BANK_CARD);
    return { key: v, known: false, label: v || '未选择', hint: '' };
  },

  carrierLabel(value) {
    const v = String(value || '');
    if (this.carrier.meta[v]) return this.carrier.meta[v].label;
    return v || '—';
  },

  /* 物流状态：四态单向，返回 index 与 next 便于渲染进度条 */
  shipmentStatus(value) {
    const v = String(value || '');
    const index = this.shipment.order.indexOf(v);
    if (index >= 0) {
      return Object.assign({
        key: v, index, next: this.shipment.order[index + 1] || '', known: true,
      }, this.shipment.meta[v]);
    }
    return { key: v, index: -1, next: '', known: false, label: v || '待发货', cls: 'sp-none' };
  },

  memberLevel(level) {
    let v = String(level || 'REGULAR').toUpperCase();
    if (v === 'NORMAL') v = 'REGULAR'; /* 旧占位名兜底 */
    if (this.member.meta[v]) return Object.assign({ key: v, known: true }, this.member.meta[v]);
    return { key: v, known: false, label: v, discount: 1.0, afterSaleDays: 14, minSpent: 0 };
  },

  /* 按累计消费（仅统计交易完成订单的实付金额，口径同后端 OrderQueryService.sumCompletedSpent）判档 */
  memberLevelBySpent(spent) {
    const v = Number(spent) || 0;
    if (v >= this.member.meta.GOLD.minSpent) return this.memberLevel('GOLD');
    if (v >= this.member.meta.SILVER.minSpent) return this.memberLevel('SILVER');
    return this.memberLevel('REGULAR');
  },

  afterSaleStatus(value) {
    const v = String(value || '');
    if (this.afterSale.meta[v]) return Object.assign({ key: v, known: true }, this.afterSale.meta[v]);
    const up = v.toUpperCase();
    if (/COMPLETE|DONE|PASS|APPROVE|ACCEPT/.test(up)) return Object.assign({ key: v, known: false }, this.afterSale.meta.COMPLETED);
    if (/REJECT|REFUSE|DENY/.test(up)) return Object.assign({ key: v, known: false }, this.afterSale.meta.REJECTED);
    return Object.assign({ key: v, known: false }, this.afterSale.meta.PENDING);
  },

  afterSaleResultType(value) {
    const v = String(value || '').toUpperCase();
    if (this.resultType.meta[v]) return Object.assign({ key: v, known: true }, this.resultType.meta[v]);
    return { key: v, known: false, label: v || '处理结果', hint: '' };
  },
};
