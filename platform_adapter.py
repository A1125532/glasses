import platform
import os

def is_windows() -> bool:
    return platform.system() == "Windows"

def is_linux() -> bool:
    return platform.system() == "Linux"

# Whisper 模型選擇：Windows 用 small，Pi 預設用 tiny（可用環境變數覆蓋）
def get_whisper_model_name() -> str:
    default = "tiny" if is_linux() else "small"
    return os.getenv("WHISPER_MODEL", default)

# 錄音設備：先簡化讓 sounddevice 自己選 default
def get_input_device():
    # 若你之後要強制指定設備 index，可以改這裡
    return None

# TTS 播放模式
# - "direct": Azure SDK 直接播（適合 Windows）
# - "file-aplay": 先輸出 wav，再用 aplay 播（適合 Raspberry Pi）
def get_tts_mode() -> str:
    if is_linux():
        return os.getenv("TTS_MODE", "file-aplay")
    return os.getenv("TTS_MODE", "direct")

# 位置取得模式：
# - Windows 用 Wi-Fi + Google Geolocation
# - Linux/樹莓派 用 GPS（若失敗會 fallback IP）
def get_location_mode() -> str:
    if is_windows():
        return os.getenv("LOCATION_MODE", "wifi")
    return os.getenv("LOCATION_MODE", "gps")

# 樹莓派 GPS 的序列埠（可依實際情況改）
def get_gps_serial_port() -> str:
    return os.getenv("GPS_SERIAL_PORT", "/dev/ttyUSB0")
