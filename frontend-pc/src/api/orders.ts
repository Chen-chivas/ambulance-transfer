import { query, type Page } from './business'
import { request } from './http'

export const orderLabels = { PENDING_QUOTE: '等待报价', QUOTING: '报价中', CONFIRMED: '已确认', DISPATCHED: '已派车', EN_ROUTE: '前往上车点', ARRIVED: '已到上车点', ON_BOARD: '患者已上车', COMPLETED: '已完成', CANCELLED: '已取消' }
export type OrderStatus = keyof typeof orderLabels
export type OrderMode = 'MOCK' | 'ADMIN' | 'COMPANY' | 'DISPATCH' | 'DRIVER'
export const quoteLabels = { PENDING: '待选择', WON: '已中标', LOST: '未中标' }
export interface TransferOrder {
  id: number; orderNo: string; userName: string; userPhone: string; originAddress: string; destAddress: string
  serviceLevel: 'BASIC' | 'MONITORING'; patientNote: string | null; status: OrderStatus
  assignedCompanyId: number | null; assignedCompanyName: string | null; finalAmount: number | null
  assignedVehicleId: number | null; assignedDriverId: number | null; assignedNurseId: number | null
  assignedPlateNo: string | null; assignedDriverName: string | null; assignedNurseName: string | null
  myQuoteId: number | null; myAmount: number | null; myQuoteStatus: keyof typeof quoteLabels | null
  /** 费用结算：实收金额，null 表示尚未结算 */
  actualAmount: number | null
  /** 费用结算：费用备注（说明实收与报价差额的原因） */
  feeRemark: string | null
  /** 费用结算：是否收取空驶费 */
  mayChargeEmptyRun: boolean | null
  /** 取消原因，仅在已取消时有值 */
  cancelReason: string | null
  createdAt: string; updatedAt: string
}
export interface Quote { id: number; companyId: number; companyName: string; amount: number; remark: string | null; status: keyof typeof quoteLabels; eligible: boolean; updatedAt: string }
export interface OrderLog { id: number; fromStatus: OrderStatus | null; toStatus: OrderStatus; eventType: 'STATUS_CHANGE' | 'FEE_CHANGE' | 'RATING'; remark: string; createdAt: string }
/** 订单评价：转运完成后由下单人对中标车行评分。 */
export interface OrderRating { id: number; orderId: number; score: number; comment: string | null; createdAt: string }
export interface OrderDetail { order: TransferOrder; quotes: Quote[]; timeline: OrderLog[]; rating: OrderRating | null }
export const orderBase = (mode: OrderMode) => mode === 'MOCK' ? '/mock/orders' : mode === 'ADMIN' ? '/admin/orders' : mode === 'DRIVER' ? '/driver/tasks' : '/company/orders'
export const listOrders = (mode: OrderMode, tab: string, params: Record<string, string | number>) => request<Page<TransferOrder>>(`${orderBase(mode)}${mode === 'COMPANY' ? `/${tab}` : mode === 'DISPATCH' ? '/assigned' : ''}?${query(params)}`)
export function money(value: number | null) { return value === null ? '—' : `¥${value.toFixed(2)}` }
export function orderTime(value: string) { return new Date(/(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value : `${value}Z`).toLocaleString('zh-CN', { hour12: false }) }
export function accepting(status: OrderStatus) { return status === 'PENDING_QUOTE' || status === 'QUOTING' }

/** 是否允许当前视图取消该订单：已完成/已取消不可取消；下单人只能在派车前取消。 */
export function cancellable(mode: OrderMode, status: OrderStatus) {
  if (status === 'COMPLETED' || status === 'CANCELLED') return false
  if (mode === 'MOCK') return status === 'PENDING_QUOTE' || status === 'QUOTING' || status === 'CONFIRMED'
  // 管理员可取消途中订单；已上车(ON_BOARD)后状态机不允许取消
  if (mode === 'ADMIN') return status !== 'ON_BOARD'
  return false
}

/** 是否可结算：仅已送达且尚未结算。 */
export function settleable(mode: OrderMode, order: TransferOrder) {
  if (order.status !== 'COMPLETED' || order.actualAmount !== null) return false
  return mode === 'ADMIN' || mode === 'DISPATCH' || mode === 'COMPANY'
}

export const cancelOrder = (mode: OrderMode, id: number, reason: string) =>
  request<TransferOrder>(`${orderBase(mode)}/${id}/cancel`, 'POST', { reason })

export const settleOrder = (mode: OrderMode, id: number,
                            payload: { actualAmount: number; emptyRunFee: boolean; feeRemark: string }) =>
  request<TransferOrder>(`${orderBase(mode)}/${id}/settle`, 'POST', payload)

/** 是否可评价：仅下单人对已完成且尚未评价的订单。 */
export function ratable(mode: OrderMode, order: TransferOrder, rating: OrderRating | null) {
  return mode === 'MOCK' && order.status === 'COMPLETED' && !rating
}

export const rateOrder = (id: number, payload: { score: number; comment: string }) =>
  request<OrderRating>(`/mock/orders/${id}/rating`, 'POST', payload)

/** 星级展示：★★★★☆ */
export function stars(score: number) {
  const n = Math.max(0, Math.min(5, Math.round(Number(score) || 0)))
  return '★'.repeat(n) + '☆'.repeat(5 - n)
}
