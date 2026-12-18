const { toMap } = require('./geo')
const { localTime } = require('./orders')

function mapData({ order, vehicle, trail }) {
  const markers = []
  function add(id, latitude, longitude, content, icon, color) {
    if (latitude == null || longitude == null) return
    markers.push({
      id, ...toMap({ latitude, longitude }),
      iconPath: '/assets/' + icon + '.png', width: 26, height: 32,
      callout: { content, color: '#ffffff', bgColor: color, fontSize: 12, borderRadius: 6, padding: 5, display: 'ALWAYS' }
    })
  }
  add(1, order.originLat, order.originLng, '上车点', 'start', '#00796b')
  add(2, order.destLat, order.destLng, '目的地', 'end', '#bd5528')
  const position = vehicle && vehicle.position
  if (position) {
    add(3, position.latitude, position.longitude, vehicle.online ? '车辆' : '最后位置',
      vehicle.online ? 'car' : 'offline', vehicle.online ? '#235da9' : '#687982')
  }
  const points = (trail || []).map(toMap)
  const bounds = markers.map(({ latitude, longitude }) => ({ latitude, longitude }))
  const center = bounds[0] || points[0]
  const positionText = position
    ? (vehicle.online ? '车辆定位更新于 ' : '定位已过期，最后更新于 ') + localTime(position.recordedAt)
    : vehicle ? '等待车辆上报位置' : ''
  return {
    markers, center: center || null, positionText,
    bounds: bounds.concat(points),
    lines: points.length > 1 ? [{ points, color: '#235da9', width: 5 }] : []
  }
}

module.exports = { mapData }
