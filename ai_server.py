import asyncio
import os
import tempfile
import time
from pathlib import Path
from typing import List, Optional, Literal

from fastapi import FastAPI, File, UploadFile
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from chat_utils import analyze_intent, chatgpt_full_reply, CHAT_SYSTEM_PROMPT
from location_utils import get_current_location
from navigation_utils import get_directions, find_nearby_places, get_directions_stepwise


class AIRequest(BaseModel):
    text: str
    # 之後若需要多裝置/多使用者，可以加 session_id 來分開對話
    conversation_history: Optional[List[dict]] = None
    # 手機 A 目前正在導航的目的地（例如「高雄火車站」「最近的全家」）
    current_destination: Optional[str] = None
    # 手機即時 GPS「lat,lng」，每次請求都會更新，導航會依目前所在位置重新算路線
    origin: Optional[str] = None


class AIResponse(BaseModel):
    reply: str
    intent: Literal["navigate", "search", "chat"]
    origin_used: Optional[str] = None


class NavigateTickRequest(BaseModel):
    """前端背景定時呼叫：依目前 GPS 重新算路，播報下一步／是否偏離"""
    origin: str  # "lat,lng"
    current_destination: str
    last_remaining_m: Optional[float] = None  # 上次剩餘全程距離（公尺），用於偏離偵測


class NavigateTickResponse(BaseModel):
    instruction: str
    first_step_key: str
    remaining_m: float
    steps_count: int
    warn_off_route: bool
    off_route_message: str = ""
    error: Optional[str] = None


app = FastAPI(title="Pi AI Server", description="手機 B / 樹莓派：AI 理解與決策 API")

# 供核對 UI 輪詢：眼鏡／其他裝置 POST /ai 後，手機開同一頁可看到最後一輪對話（單人單機演示用）
_last_turn: dict = {
    "user_text": "",
    "reply": "",
    "intent": "",
    "origin_used": None,
    "ts": 0.0,
}


def _clean_input(user_input: str) -> str:
    return (
        user_input.replace("！", "")
        .replace("!", "")
        .replace("。", "")
        .replace(".", "")
        .strip()
    )


# 靜態檔（手機語音導航介面）
STATIC_DIR = Path(__file__).resolve().parent / "static"
if STATIC_DIR.exists():
    app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")


@app.get("/")
async def root():
    return {"status": "ok", "message": "Pi AI Server is running."}


@app.get("/app")
async def app_page():
    """手機語音導航使用介面（請用手機瀏覽器開啟此網址）"""
    index_path = STATIC_DIR / "index.html"
    if not index_path.exists():
        return {"error": "static/index.html not found"}
    return FileResponse(index_path)


@app.get("/last_turn")
async def last_turn():
    """回傳最近一次 POST /ai 的送入文字與回覆，供核對用 UI 輪詢。"""
    return _last_turn


@app.post("/navigate_tick", response_model=NavigateTickResponse)
async def navigate_tick_endpoint(body: NavigateTickRequest) -> NavigateTickResponse:
    """背景導航：依目前位置回傳下一步指引；若剩餘距離異常增加則提示可能偏離路線"""
    parts = body.origin.strip().split(",")
    if len(parts) != 2:
        return NavigateTickResponse(
            instruction="",
            first_step_key="",
            remaining_m=0,
            steps_count=0,
            warn_off_route=False,
            error="座標格式錯誤",
        )
    try:
        lat, lng = float(parts[0]), float(parts[1])
    except ValueError:
        return NavigateTickResponse(
            instruction="",
            first_step_key="",
            remaining_m=0,
            steps_count=0,
            warn_off_route=False,
            error="座標無法解析",
        )
    if not (-90 <= lat <= 90 and -180 <= lng <= 180):
        return NavigateTickResponse(
            instruction="",
            first_step_key="",
            remaining_m=0,
            steps_count=0,
            warn_off_route=False,
            error="座標超出範圍",
        )

    origin = f"{lat},{lng}"
    leg, steps = await get_directions_stepwise(origin, body.current_destination)
    if not leg or not steps:
        err = steps[0] if steps else "無法取得路線"
        return NavigateTickResponse(
            instruction="",
            first_step_key="",
            remaining_m=0,
            steps_count=0,
            warn_off_route=False,
            error=str(err),
        )

    remaining_m = float(leg["distance"].get("value", 0))
    first = steps[0]
    first_key = (first.get("text") or "")[:80]
    warn = False
    off_msg = ""
    if body.last_remaining_m is not None and remaining_m > body.last_remaining_m + 120:
        warn = True
        off_msg = (
            "您可能偏離路線，已重新計算。"
            f"接下來{first['text']}，約 {first['distance']}。"
        )
    if remaining_m < 80 and len(steps) <= 1:
        instruction = f"即將抵達目的地。{first['text']}，約 {first['distance']}。"
    elif warn:
        instruction = off_msg
    else:
        instruction = f"接下來{first['text']}，約 {first['distance']}。"

    return NavigateTickResponse(
        instruction=instruction,
        first_step_key=first_key,
        remaining_m=remaining_m,
        steps_count=len(steps),
        warn_off_route=warn,
        off_route_message=off_msg,
    )


@app.post("/transcribe")
async def transcribe_endpoint(file: UploadFile = File(...)):
    """
    接收瀏覽器錄音（webm/wav 等），用本機 Whisper 轉文字。
    手機上 Chrome 的「網頁語音辨識」常無法使用，但錄音＋此 API 通常可正常運作。
    需安裝 ffmpeg（Whisper 讀取 webm 時會用到）。
    """
    suffix = Path(file.filename or "audio.webm").suffix.lower()
    if suffix not in (".webm", ".wav", ".mp3", ".m4a", ".ogg", ".mp4"):
        suffix = ".webm"
    content = await file.read()
    if len(content) < 200:
        return {"text": "", "error": "錄音太短或空白"}

    tmp_path = None
    try:
        fd, tmp_path = tempfile.mkstemp(suffix=suffix)
        os.close(fd)
        with open(tmp_path, "wb") as f:
            f.write(content)

        try:
            from whisper_util import load_model
        except ImportError:
            return {
                "text": "",
                "error": "雲端未安裝 Whisper，請使用網頁文字輸入。",
            }

        loop = asyncio.get_event_loop()

        def _run():
            model = load_model()
            return model.transcribe(tmp_path, fp16=False, language="zh")

        result = await loop.run_in_executor(None, _run)
        text = (result.get("text") or "").strip()
        return {"text": text}
    except Exception as e:
        return {"text": "", "error": str(e)}
    finally:
        if tmp_path and os.path.isfile(tmp_path):
            try:
                os.unlink(tmp_path)
            except OSError:
                pass


async def __ai_endpoint_impl(body: AIRequest) -> AIResponse:
    """
    手機 A 傳入文字，這裡負責：
    1. 判斷意圖（導航 / 搜尋 / 聊天）
    2. 呼叫對應的工具（Google Maps / ChatGPT）
    3. 回傳「要唸給使用者聽」的文字
    """
    user_input = (body.text or "").strip()
    if not user_input:
        return AIResponse(reply="我沒有聽清楚，你可以再說一次嗎？", intent="chat")

    clean_input = _clean_input(user_input)

    def _get_origin():
        """優先使用手機傳入的起點，否則用伺服器端定位"""
        if body.origin and "," in body.origin:
            parts = body.origin.strip().split(",")
            if len(parts) == 2:
                try:
                    lat, lng = float(parts[0]), float(parts[1])
                    if -90 <= lat <= 90 and -180 <= lng <= 180:
                        return lat, lng
                except ValueError:
                    pass
        return get_current_location()

    # 🔁 導航中：沿用剛才的起點與目的地
    if body.current_destination:
        next_step_kw = ["下一步", "繼續", "下一段", "接下來", "然後呢"]
        if any(kw in clean_input for kw in next_step_kw):
            lat, lng = _get_origin()
            if lat is None or lng is None:
                return AIResponse(
                    reply="我目前無法定位你的位置。請在瀏覽器允許定位權限，我才能依你現在的位置更新路線。",
                    intent="navigate",
                )
            origin = f"{lat},{lng}"
            leg, steps = await get_directions_stepwise(origin, body.current_destination)
            if not leg or not steps:
                return AIResponse(reply="無法取得路線。", intent="navigate", origin_used=origin)
            take = min(2, len(steps))
            chunk = steps[:take]
            parts = [
                f"已依你目前的所在位置更新路線。從 {leg['start_address']} 出發，全程約 {leg['distance']['text']}。"
            ]
            for i, s in enumerate(chunk, start=1):
                parts.append(f"第 {i} 步：{s['text']}，約 {s['distance']}。")
            if len(steps) > take:
                parts.append("走完這段後說「下一步」，我會再依你當時的位置更新路線。")
            else:
                parts.append("照著走就會抵達目的地。")
            return AIResponse(reply="".join(parts), intent="navigate", origin_used=origin)

        remaining_keywords = [
            "還有多久", "多久到", "多遠", "距離", "還有多遠",
            "要走多久", "要多久", "需要多久", "走多久", "多久時間",
            "時間", "幾分鐘", "多長時間", "大概多久",
        ]
        if any(kw in clean_input for kw in remaining_keywords):
            lat, lng = _get_origin()
            if lat is None or lng is None:
                return AIResponse(
                    reply="我目前無法定位你的位置，暫時無法計算剩餘距離與時間。",
                    intent="navigate",
                )

            origin = f"{lat},{lng}"
            nav_reply = get_directions(origin, body.current_destination, mode="walking")
            return AIResponse(reply=nav_reply, intent="navigate", origin_used=origin)

    # 結束導航 / 結束：回傳一句話交給前端，前端再結束導航流程
    if any(kw in clean_input for kw in ["結束導航", "结束导航", "再見", "再见", "結束", "结束", "掰掰"]):
        return AIResponse(reply="好的，已結束導航，下次再見！", intent="chat")

    # 1️⃣ 判斷意圖
    intent_data = await analyze_intent(clean_input)
    intent = intent_data.get("intent", "chat")

    # 2️⃣ 導航
    if intent == "navigate":
        destination = intent_data.get("destination", "").strip()
        # 若 ChatGPT 沒有清楚給出 destination，就沿用目前導航目的地
        if not destination and body.current_destination:
            destination = body.current_destination.strip()

        if not destination:
            return AIResponse(
                reply="請告訴我目的地，例如『帶我去高雄火車站』。",
                intent="navigate",
            )

        lat, lng = _get_origin()
        if lat is None or lng is None:
            return AIResponse(
                reply="我目前無法定位你的位置，請確認網路或 GPS 是否正常。",
                intent="navigate",
            )

        origin = f"{lat},{lng}"
        leg, steps = await get_directions_stepwise(origin, destination)
        if not leg:
            error_msg = steps[0] if steps else "抱歉，找不到可行的路線。"
            return AIResponse(reply=error_msg, intent="navigate", origin_used=origin)
        parts: list[str] = []
        parts.append(
            f"好的，開始導航到「{destination}」。"
            f"從 {leg['start_address']} 出發，全程約 {leg['distance']['text']}。"
        )
        first_n = 2
        for i, step in enumerate(steps[:first_n], start=1):
            parts.append(f"第 {i} 步：{step['text']}，約 {step['distance']}。")
        parts.append(
            "走完這段後說「下一步」，我會依你當時的位置更新路線。如需結束請說「結束導航」。"
        )
        return AIResponse(reply="".join(parts), intent="navigate", origin_used=origin)

    # 3️⃣ 搜尋附近地點
    if intent == "search":
        keyword = intent_data.get("keyword", "").strip()
        if not keyword:
            return AIResponse(
                reply="請告訴我你想找什麼，例如『附近有咖啡廳嗎？』。",
                intent="search",
            )

        lat, lng = _get_origin()
        if lat is None or lng is None:
            return AIResponse(
                reply="我目前無法定位你的位置，請確認網路或 GPS 是否正常。",
                intent="search",
            )

        _place_name, info = find_nearby_places(keyword, lat, lng)
        return AIResponse(reply=info, intent="search")

    # 4️⃣ 一般聊天（帶入對話紀錄與導航情境）
    system_content = CHAT_SYSTEM_PROMPT
    if body.current_destination:
        system_content += (
            f"\n\n（目前使用者正在導航中，目的地是：「{body.current_destination}」。"
            "回答時請記住這次導航的情境，簡短回應。）"
        )
    conversation_history = [{"role": "system", "content": system_content}]
    if body.conversation_history:
        conversation_history.extend(body.conversation_history)

    reply = await chatgpt_full_reply(conversation_history, user_input)
    return AIResponse(reply=reply, intent="chat")


@app.post("/ai", response_model=AIResponse)
async def ai_endpoint(body: AIRequest) -> AIResponse:
    global _last_turn
    resp = await __ai_endpoint_impl(body)
    ui = (body.text or "").strip()
    _last_turn = {
        "user_text": ui,
        "reply": resp.reply,
        "intent": resp.intent,
        "origin_used": resp.origin_used,
        "ts": time.time(),
    }
    return resp


# 方便直接用 `python ai_server.py` 啟動（開發測試用）
if __name__ == "__main__":
    import uvicorn

    uvicorn.run("ai_server:app", host="0.0.0.0", port=8000, reload=False)


