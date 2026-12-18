import type { TransferOrder } from './orders'

export interface Position { latitude: number; longitude: number; accuracy: number | null; speed: number | null; heading: number | null; source: 'GPS' | 'PHONE'; recordedAt: string }
export interface VehiclePosition { id: number; companyId: number; plateNo: string; status: string; serviceLevel: string; position: Position | null; online: boolean; revision: string }
export interface VehicleChanges { changed: VehiclePosition[]; removed: number[] }
export interface OrderTrack { order: TransferOrder; vehicle: VehiclePosition | null; trail: Position[] }
export interface MapPoint { latitude: number; longitude: number; label: string; key?: number; kind?: 'origin' | 'destination' | 'vehicle' | 'offline' }

export function getLocation(): Promise<GeolocationPosition> {
  return new Promise((resolve, reject) => {
    if (!window.isSecureContext) return reject(new Error('手机定位需要通过 HTTPS 访问；电脑本地调试可使用 localhost。'))
    if (!navigator.geolocation) return reject(new Error('当前浏览器不支持定位。'))
    navigator.geolocation.getCurrentPosition(resolve, e => reject(new Error(e.code === 1 ? '未获得定位权限，请在浏览器设置中允许位置访问。' : e.code === 3 ? '定位超时，请到信号较好的地方重试。' : '暂时无法获取位置，请检查手机定位开关。')), { enableHighAccuracy: true, timeout: 15000, maximumAge: 5000 })
  })
}
