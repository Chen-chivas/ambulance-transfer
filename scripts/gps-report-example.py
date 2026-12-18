"""Send one GPS fix or simulate movement between two WGS84 points."""
import argparse
from datetime import datetime, timezone
import json
import math
import os
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server', required=True, help='API origin, for example https://example.com')
    parser.add_argument('--latitude', type=float, required=True)
    parser.add_argument('--longitude', type=float, required=True)
    parser.add_argument('--accuracy', type=float)
    parser.add_argument('--speed', type=float, help='Metres per second')
    parser.add_argument('--to-latitude', type=float, help='Simulation destination latitude')
    parser.add_argument('--to-longitude', type=float, help='Simulation destination longitude')
    parser.add_argument('--points', type=int, default=12, help='Fixes per simulation, including start and end (default: 12)')
    parser.add_argument('--interval', type=float, default=5.0, help='Seconds between simulated fixes (default: 5)')
    args = parser.parse_args()
    token = os.environ.get('GPS_DEVICE_TOKEN')
    if not token:
        parser.error('Set GPS_DEVICE_TOKEN to the device token first.')
    if not -90 <= args.latitude <= 90 or not -180 <= args.longitude <= 180:
        parser.error('Coordinates must be WGS84 degrees within their valid range.')
    simulate = args.to_latitude is not None or args.to_longitude is not None
    if simulate:
        if args.to_latitude is None or args.to_longitude is None:
            parser.error('Provide both --to-latitude and --to-longitude.')
        if not -90 <= args.to_latitude <= 90 or not -180 <= args.to_longitude <= 180:
            parser.error('Destination coordinates are out of range.')
        if args.points < 2 or not math.isfinite(args.interval) or args.interval <= 0:
            parser.error('Use at least 2 points and a positive, finite interval.')

    count = args.points if simulate else 1
    url = args.server.rstrip('/') + '/api/gps/report'
    headers = {'Content-Type': 'application/json'}
    try:
        for index in range(count):
            latitude, longitude = args.latitude, args.longitude
            if simulate:
                fraction = index / (count - 1)
                latitude += (args.to_latitude - latitude) * fraction
                longitude += (args.to_longitude - longitude) * fraction
            body = {
                'latitude': latitude, 'longitude': longitude,
                'accuracy': args.accuracy, 'speed': args.speed,
                'recordedAt': datetime.now(timezone.utc).isoformat(),
            }
            request = Request(url, data=json.dumps(body).encode(), headers=headers, method='POST')
            request.add_unredirected_header('X-Device-Token', token)
            with urlopen(request, timeout=15) as response:
                if response.status != 204:
                    print(f'Unexpected HTTP {response.status} when sending fix {index + 1}.', file=sys.stderr)
                    return 1
            print(f'Fix {index + 1}/{count} accepted ({latitude:.6f}, {longitude:.6f}).', flush=True)
            if index + 1 < count:
                time.sleep(args.interval)
    except HTTPError as error:
        print(f'HTTP {error.code}: {error.read().decode("utf-8", errors="replace")}', file=sys.stderr)
        return 1
    except (URLError, TimeoutError) as error:
        print(f'Connection failed: {error}', file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130
    return 0


if __name__ == '__main__':
    sys.exit(main())
