# Pi 專案：雲端只跑 ai_server（FastAPI + 靜態網頁）
FROM python:3.11-slim-bookworm

RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY requirements-cloud.txt requirements.txt
RUN pip install --no-cache-dir -r requirements.txt

COPY . .

# 雲端 Linux 無 GPS，用 wifi/IP 定位（客戶端仍會傳 origin）
ENV LOCATION_MODE=wifi

# Railway / Render 等會注入 PORT；本機預設 8000
ENV PORT=8000
EXPOSE 8000

CMD sh -c "uvicorn ai_server:app --host 0.0.0.0 --port ${PORT:-8000}"
