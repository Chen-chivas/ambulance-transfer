const { PI, sin, cos, sqrt, abs } = Math

function toMap({ latitude, longitude }) {
  if (longitude < 72.004 || longitude > 137.8347 || latitude < 0.8293 || latitude > 55.8271) {
    return { latitude, longitude }
  }
  const east = longitude - 105
  const north = latitude - 35
  const ripple = (20 * sin(6 * east * PI) + 20 * sin(2 * east * PI)) * 2 / 3
  const northShift = -100 + 2 * east + 3 * north + 0.2 * north * north +
    0.1 * east * north + 0.2 * sqrt(abs(east)) + ripple +
    (20 * sin(north * PI) + 40 * sin(north * PI / 3) +
      160 * sin(north * PI / 12) + 320 * sin(north * PI / 30)) * 2 / 3
  const eastShift = 300 + east + 2 * north + 0.1 * east * east +
    0.1 * east * north + 0.1 * sqrt(abs(east)) + ripple +
    (20 * sin(east * PI) + 40 * sin(east * PI / 3) +
      150 * sin(east * PI / 12) + 300 * sin(east * PI / 30)) * 2 / 3
  const radians = latitude * PI / 180
  const eccentricitySquared = 0.006693421622965943
  const factor = 1 - eccentricitySquared * sin(radians) ** 2
  const radius = 6378245 / sqrt(factor)
  return {
    latitude: latitude + northShift * 180 * factor / (PI * radius * (1 - eccentricitySquared)),
    longitude: longitude + eastShift * 180 / (PI * radius * cos(radians))
  }
}

function fromMap({ latitude, longitude }) {
  const point = { latitude, longitude }
  for (let iteration = 0; iteration < 4; iteration++) {
    const projected = toMap(point)
    point.latitude += latitude - projected.latitude
    point.longitude += longitude - projected.longitude
  }
  return point
}

function locate() {
  return new Promise((resolve, reject) => wx.getLocation({
    type: 'wgs84', isHighAccuracy: true, highAccuracyExpireTime: 5000,
    success: resolve,
    fail: () => reject(new Error('无法获取位置，请检查定位开关和微信位置权限'))
  }))
}

module.exports = { toMap, fromMap, locate }
