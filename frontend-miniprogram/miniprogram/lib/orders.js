const labels = {
  WAITING_DISPATCH: '正在匹配车辆', DISPATCHED: '已派车', EN_ROUTE: '前往上车点',
  ARRIVED: '已到上车点', ON_BOARD: '患者已上车', COMPLETED: '已送达',
  CANCELLED: '已取消', TERMINATED: '异常终止', PENDING_QUOTE: '等待报价',
  QUOTING: '报价中', CONFIRMED: '已确认'
}

const steps = {
  DISPATCHED: { action: 'depart', label: '确认出发' },
  EN_ROUTE: { action: 'arrive', label: '已到达上车点' },
  ARRIVED: { action: 'pickup', label: '患者已上车' },
  ON_BOARD: { action: 'complete', label: '确认送达' }
}

function localTime(value) {
  if (!value) return ''
  const date = new Date(/(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value : value + 'Z')
  const pad = number => String(number).padStart(2, '0')
  return date.getFullYear() + '-' + pad(date.getMonth() + 1) + '-' + pad(date.getDate()) +
    ' ' + pad(date.getHours()) + ':' + pad(date.getMinutes())
}

function displayOrder(order) {
  return {
    ...order,
    label: labels[order.status] || order.status,
    finished: ['COMPLETED', 'CANCELLED', 'TERMINATED'].includes(order.status),
    level: order.serviceLevel === 'MONITORING' ? '监护型' : '基础型',
    time: localTime(order.createdAt)
  }
}

const base = driver => driver ? '/driver/tasks' : '/customer/orders'
module.exports = { displayOrder, base, steps, localTime, labels }
