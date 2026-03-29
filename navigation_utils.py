import os
import re
import requests
from location_utils import GOOGLE_MAPS_API_KEY as LOCATION_API_KEY

# 優先使用環境變數，如果沒有則使用 location_utils 中的 API key
GOOGLE_MAPS_API_KEY = os.getenv("GOOGLE_MAPS_API_KEY") or LOCATION_API_KEY

def get_directions(origin: str, destination: str, mode: str = "driving") -> str:
    if not GOOGLE_MAPS_API_KEY:
        return "尚未設定 GOOGLE_MAPS_API_KEY，無法查詢路線。"

    url = "https://maps.googleapis.com/maps/api/directions/json"
    params = {
        "origin": origin,
        "destination": destination,
        "mode": mode,
        "language": "zh-TW",
        "key": GOOGLE_MAPS_API_KEY,
    }
    data = requests.get(url, params=params).json()

    if data.get("status") != "OK":
        return "抱歉，找不到可行的路線。"

    leg = data["routes"][0]["legs"][0]
    distance = leg["distance"]["text"]
    duration = leg["duration"]["text"]
    start_address = leg["start_address"]
    end_address = leg["end_address"]

    return f"從 {start_address} 到 {end_address} 約需 {duration}，距離 {distance}。"

def find_nearby_places(keyword: str, lat: float, lng: float, radius: int = 3000):
    if not GOOGLE_MAPS_API_KEY:
        return None, "尚未設定 GOOGLE_MAPS_API_KEY，無法搜尋附近地點。"

    keyword_map = {
        "餐廳": "restaurant",
        "飯店": "hotel",
        "旅館": "hotel",
        "超商": "convenience store",
        "便利商店": "convenience store",
        "7-11": "convenience store",
        "711": "convenience store",
        "咖啡": "cafe",
        "咖啡廳": "cafe",
        "加油站": "gas station",
        "醫院": "hospital",
        "藥局": "pharmacy",
        "學校": "school",
        "公園": "park",
        "銀行": "bank",
        "停車場": "parking",
        "超市": "supermarket",
        "百貨": "shopping mall",
    }

    search_term = keyword_map.get(keyword, keyword)

    url = "https://maps.googleapis.com/maps/api/place/nearbysearch/json"
    params = {
        "key": GOOGLE_MAPS_API_KEY,
        "location": f"{lat},{lng}",
        "radius": radius,
        "keyword": search_term,
        "language": "zh-TW",
    }

    data = requests.get(url, params=params).json()
    results = data.get("results", [])
    if not results:
        return None, f"附近沒有找到關於「{keyword}」的地點，可以試試說『餐廳』或『超商』等較大的類別。"

    nearest = results[0]
    name = nearest["name"]
    address = nearest.get("vicinity", "無地址資訊")

    info = f"離你最近的是「{name}」，地址在 {address}。"
    return name, info

def geocode_address(address: str):
    """將地址或地名轉換為經緯度或完整地址"""
    if not GOOGLE_MAPS_API_KEY:
        return None, None, address
    
    # 如果是經緯度格式，直接返回
    if re.match(r'^-?\d+\.?\d*,-?\d+\.?\d*$', address):
        lat, lng = map(float, address.split(','))
        return lat, lng, address
    
    url = "https://maps.googleapis.com/maps/api/geocode/json"
    params = {
        "address": address,
        "language": "zh-TW",
        "key": GOOGLE_MAPS_API_KEY,
    }
    res = requests.get(url, params=params).json()
    
    if res.get("status") == "OK" and res.get("results"):
        location = res["results"][0]["geometry"]["location"]
        formatted_address = res["results"][0]["formatted_address"]
        return location["lat"], location["lng"], formatted_address
    
    # 如果地理編碼失敗，返回原始地址
    return None, None, address

async def get_directions_stepwise(origin: str, destination: str, mode: str = "walking"):
    if not GOOGLE_MAPS_API_KEY:
        return None, ["尚未設定 GOOGLE_MAPS_API_KEY，無法導航。"]

    # 嘗試將目的地轉換為完整地址
    dest_lat, dest_lng, dest_formatted = geocode_address(destination)
    if dest_lat and dest_lng:
        destination = f"{dest_lat},{dest_lng}"
    elif dest_formatted:
        destination = dest_formatted

    url = "https://maps.googleapis.com/maps/api/directions/json"
    params = {
        "origin": origin,
        "destination": destination,
        "mode": mode,
        "language": "zh-TW",
        "key": GOOGLE_MAPS_API_KEY,
    }
    res = requests.get(url, params=params).json()

    status = res.get("status")
    if status != "OK":
        error_msg = f"抱歉，找不到可行的路線。"
        if status == "ZERO_RESULTS":
            error_msg = f"抱歉，找不到從起點到「{destination}」的路線。"
        elif status == "NOT_FOUND":
            error_msg = f"抱歉，找不到目的地「{destination}」。"
        elif status == "REQUEST_DENIED":
            error_msg = "API 請求被拒絕，請檢查 API key 是否正確。"
        print(f"❌ Google Maps API 錯誤：{status} - {res.get('error_message', '')}")
        return None, [error_msg]

    leg = res["routes"][0]["legs"][0]
    steps_raw = leg["steps"]

    steps = []
    for step in steps_raw:
        instruction = re.sub(r"<[^>]+>", "", step["html_instructions"])
        end_loc = step["end_location"]
        steps.append({
            "text": instruction,
            "distance": step["distance"]["text"],
            "end_lat": end_loc["lat"],
            "end_lng": end_loc["lng"],
        })
    return leg, steps
