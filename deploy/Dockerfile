# Сервер Jarvis на VPS (блок 18, пункт 7).
# Сборка из корня репозитория:
#   docker build -f deploy/Dockerfile -t jarvis-server:1.1.0 .
FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    JARVIS_HOST=0.0.0.0 \
    JARVIS_PORT=8150 \
    JARVIS_DB=/data/jarvis.db

# PDF-отчёты: fpdf2 нужен TTF-шрифт с кириллицей (в Windows — Arial, в Linux — DejaVuSans).
RUN apt-get update \
    && apt-get install -y --no-install-recommends fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY server/requirements.txt /app/server/requirements.txt
RUN pip install --no-cache-dir -r /app/server/requirements.txt

COPY server/ /app/server/
WORKDIR /app/server

VOLUME ["/data"]
EXPOSE 8150

CMD ["python", "-m", "jarvis_server"]
