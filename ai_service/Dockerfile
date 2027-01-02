FROM python:3.11-slim-bookworm

WORKDIR /app

# Prevents Python from writing .pyc files and buffering stdout/err
ENV PYTHONDONTWRITEBYTECODE=1
ENV PYTHONUNBUFFERED=1
ENV PYTHONPATH=/app
ARG APP_ENV=stage
ENV APP_ENV=${APP_ENV}

# Fixed non-root user (uid/gid 10001) the service runs as. Created up front so
# the build steps below can hand it the few directories it writes at runtime.
RUN groupadd -g 10001 app \
    && useradd -u 10001 -g app -m -d /home/app -s /usr/sbin/nologin app \
    && chown 10001:10001 /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# Bake the NLTK corpora the video pipeline needs INTO the image. Downloading
# them at runtime is a blocking network call on a request path, and NLTK's
# servers rate-limit (429/503) — which stalled content generation past the
# client timeout. Build-time failure here is non-fatal: the app still starts
# and falls back to a one-shot background fetch.
ENV NLTK_DATA=/usr/local/share/nltk_data
RUN python -m nltk.downloader -d /usr/local/share/nltk_data \
        averaged_perceptron_tagger cmudict || true; \
    mkdir -p /usr/local/share/nltk_data && chown -R 10001:10001 /usr/local/share/nltk_data
# Install system dependencies for Playwright (Chromium) manually
# Install system dependencies for Playwright (Chromium) manually
# Using libgtk-3-0 to pull in most GUI dependencies including atk/atspi
RUN apt-get update && apt-get install -y \
    ffmpeg \
    libnss3 \
    libnspr4 \
    libatk1.0-0 \
    libatk-bridge2.0-0 \
    libcups2 \
    libdrm2 \
    libxkbcommon0 \
    libxcomposite1 \
    libxdamage1 \
    libxfixes3 \
    libxrandr2 \
    libgbm1 \
    libpango-1.0-0 \
    libcairo2 \
    libasound2 \
    libxshmfence1 \
    libglu1-mesa \
    fonts-liberation \
    fonts-noto \
    libgtk-3-0 \
    && rm -rf /var/lib/apt/lists/*

# Browsers go to a fixed shared path (not root's HOME) so the non-root user finds them.
ENV PLAYWRIGHT_BROWSERS_PATH=/opt/ms-playwright
RUN playwright install chromium && chmod -R a+rX /opt/ms-playwright

# Bake the local embedding model (fastembed / ONNX) into the image so a pod
# never downloads from Hugging Face at request time. ~440 MB.
ENV FASTEMBED_CACHE_PATH=/opt/fastembed
RUN python -c "from fastembed import TextEmbedding; TextEmbedding('BAAI/bge-base-en-v1.5', cache_dir='/opt/fastembed')" \
    && chown -R 10001:10001 /opt/fastembed

# Group AI class: the teacher's seat in the class room is held by a small helper
# process (classroom_bridge/bridge.py) with its OWN Python environment. The room
# and avatar kits need protobuf >= 5, while mediapipe holds the main environment
# below 5, so they cannot share one. Never fatal to the build: if the kits do not
# install or do not load, the environment is removed, the service starts as
# usual and AI classes simply stay unavailable (group/runner.server_ready()).
COPY classroom_bridge/requirements.txt /tmp/classroom-requirements.txt
RUN (python -m venv /opt/classroom \
        && /opt/classroom/bin/pip install --no-cache-dir -r /tmp/classroom-requirements.txt \
        && /opt/classroom/bin/python -I -c "from livekit import rtc; import spatius; rtc.Room()" \
        && chmod -R a+rX /opt/classroom) \
    || (echo "WARNING: class room environment not built; AI classes will be unavailable" >&2; rm -rf /opt/classroom); \
    rm -f /tmp/classroom-requirements.txt
ENV CLASSROOM_BRIDGE_PYTHON=/opt/classroom/bin/python

# The service may write next to its code (cwd-relative render scratch files),
# so the user owns the app tree, as root effectively did before.
COPY --chown=10001:10001 . /app/ai_service

EXPOSE 8077

# HOME is set only now, after the root build steps, so nothing root-owned lands
# in it. Per-user caches (Hugging Face / faster-whisper models, matplotlib,
# fontconfig, rembg, tldextract) then go somewhere the user owns.
ENV HOME=/home/app
USER 10001:10001

# --timeout-graceful-shutdown: on SIGTERM wait at most 60 s for open requests
# (long SSE streams would otherwise hold the pod until SIGKILL), then run the
# lifespan shutdown, which drains any AI-video leg the preStop hook missed.
CMD ["uvicorn", "ai_service.main:app", "--host", "0.0.0.0", "--port", "8077", "--timeout-keep-alive", "1200", "--timeout-graceful-shutdown", "60"]


