import asyncio
import whisper
from platform_adapter import get_whisper_model_name

_model = None

def load_model():
    global _model
    if _model is None:
        model_name = get_whisper_model_name()
        print(f"🔊 載入 Whisper 模型：{model_name}")
        _model = whisper.load_model(model_name)
    return _model

async def transcribe_audio(audio, samplerate: int = 16000) -> str:
    """非同步語音辨識"""
    if audio is None or len(audio) == 0:
        return ""

    loop = asyncio.get_event_loop()
    model = load_model()

    def _run():
        return model.transcribe(audio, fp16=False, language="zh")

    result = await loop.run_in_executor(None, _run)
    return result["text"].strip()
