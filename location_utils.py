import os
import re
import math
import requests
import geocoder
from platform_adapter import (
    get_location_mode,
    get_gps_serial_port,
    is_windows,
)

# 僅從環境變數讀取 GOOGLE_MAPS_API_KEY（勿將金鑰寫進 Git）
GOOGLE_MAPS_API_KEY = (os.getenv("GOOGLE_MAPS_API_KEY") or "").strip() or None

# 嘗試載入 GPS 套件（樹莓派用）
try:
    import serial
    import pynmea2
except ImportError:
    serial = None
    pynmea2 = None

def get_location_by_ip():
    g = geocoder.ip("me")
    if g.ok and g.latlng:
        return g.latlng[0], g.latlng[1]
    return None, None

def get_location_by_wifi():
    """Windows：使用 netsh + Google Geolocation API"""
    if not is_windows():
        return get_location_by_ip()

    try:
        import subprocess

        result = subprocess.run(
            ['netsh', 'wlan', 'show', 'networks', 'mode=bssid'],
            capture_output=True,
            text=True,
            encoding='utf-8',
            errors='ignore'
        )

        wifi_list = []
        current_channel = None

        for line in result.stdout.split('\n'):
            line = line.strip()

            if line.startswith("Channel"):
                current_channel = int(line.split(":", 1)[1].strip())

            elif line.startswith("BSSID"):
                mac = line.split(":", 1)[1].strip()
                wifi_list.append({
                    "macAddress": mac,
                    "signalStrength": -60,
                    "channel": current_channel or 1,
                })

            elif "Signal" in line and wifi_list:
                match_signal = re.search(r"Signal\s*:\s*(\d+)%", line)
                if match_signal:
                    quality = int(match_signal.group(1))
                    wifi_list[-1]["signalStrength"] = int((quality / 2) - 100)

        if not wifi_list or not GOOGLE_MAPS_API_KEY:
            return get_location_by_ip()

        url = f"https://www.googleapis.com/geolocation/v1/geolocate?key={GOOGLE_MAPS_API_KEY}"
        payload = {"wifiAccessPoints": wifi_list}
        res = requests.post(url, json=payload).json()

        if "location" in res:
            lat = res["location"]["lat"]
            lng = res["location"]["lng"]
            return lat, lng

        return get_location_by_ip()

    except Exception as e:
        print("❌ Wi-Fi 定位錯誤：", e)
        return get_location_by_ip()

def get_location_by_gps(timeout: float = 10.0):
    """樹莓派：透過 USB GPS 取得 NMEA，解析經緯度"""
    if serial is None or pynmea2 is None:
        print("⚠️ 未安裝 pyserial / pynmea2，無法使用 GPS，改用 IP 定位")
        return get_location_by_ip()

    port = get_gps_serial_port()
    try:
        with serial.Serial(port, 9600, timeout=1) as ser:
            import time
            start = time.time()
            while time.time() - start < timeout:
                line = ser.readline().decode('ascii', errors='ignore').strip()
                if not line.startswith(("$GPGGA", "$GPRMC")):
                    continue
                try:
                    msg = pynmea2.parse(line)
                    lat = msg.latitude
                    lon = msg.longitude
                    if lat and lon:
                        return lat, lon
                except Exception:
                    continue
    except Exception as e:
        print("❌ GPS 讀取錯誤：", e)

    return get_location_by_ip()

def get_current_location():
    """依平台 & 設定選擇 Wi-Fi / GPS / IP"""
    mode = get_location_mode()
    if mode == "wifi":
        return get_location_by_wifi()
    elif mode == "gps":
        return get_location_by_gps()
    else:
        return get_location_by_ip()

def haversine(lat1, lon1, lat2, lon2) -> float:
    """計算兩經緯度間距離（公尺）"""
    R = 6371000
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlambda = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlambda / 2) ** 2
    return R * 2 * math.atan2(math.sqrt(a), math.sqrt(1 - a))
