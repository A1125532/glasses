import os
import json
from openai import AsyncOpenAI

# 僅從環境變數讀取（本機 / Railway Variables 設定 OPENAI_API_KEY，勿寫進 Git）
OPENAI_API_KEY = (os.getenv("OPENAI_API_KEY") or "").strip() or None

if not OPENAI_API_KEY:
    print("⚠️ 未設定 OPENAI_API_KEY，ChatGPT 功能將無法使用。")

client = AsyncOpenAI(api_key=OPENAI_API_KEY) if OPENAI_API_KEY else None

INTENT_SYSTEM_PROMPT = """你是一個智慧語音助理，請根據使用者語句判斷意圖。
請只輸出 JSON 格式，包含以下三種 intent：
1️⃣ "navigate"：使用者想去某個地點，請回傳 "destination"
2️⃣ "search"：使用者想找附近的東西，請回傳 "keyword"
3️⃣ "chat"：一般對話
---
範例：
{"intent": "navigate", "destination": "台北101"}
{"intent": "search", "keyword": "餐廳"}
{"intent": "chat"}"""

CHAT_SYSTEM_PROMPT = "你是一個語音導航助理，請用簡短清楚的中文回答。"

async def analyze_intent(user_input: str) -> dict:
    """讓 ChatGPT 分析使用者意圖（導航 / 搜尋 / 聊天）"""
    if not client:
        return {"intent": "chat"}

    messages = [
        {"role": "system", "content": INTENT_SYSTEM_PROMPT},
        {"role": "user", "content": user_input},
    ]

    resp = await client.chat.completions.create(
        model="gpt-4o-mini",
        messages=messages,
        temperature=0,
    )

    try:
        intent_data = json.loads(resp.choices[0].message.content.strip())
        return intent_data
    except Exception:
        return {"intent": "chat"}

async def chatgpt_full_reply(conversation_history: list, user_input: str) -> str:
    """一般聊天回覆，會把歷史對話一起送出"""
    if not client:
        print("⚠️ 沒有 OPENAI_API_KEY，無法呼叫 ChatGPT。")
        return "目前無法連線到聊天服務。"

    conversation_history.append({"role": "user", "content": user_input})

    resp = await client.chat.completions.create(
        model="gpt-4o-mini",
        messages=conversation_history,
        temperature=0.6,
    )

    reply = resp.choices[0].message.content.strip()
    conversation_history.append({"role": "assistant", "content": reply})
    print(f"🤖 完整回覆：{reply}")
    return reply
