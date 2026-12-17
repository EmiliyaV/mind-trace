FROM python:3.11-slim AS build

WORKDIR /workspace

COPY speech-service/requirements.txt .

RUN python -m venv /opt/speech && /opt/speech/bin/pip install --no-cache-dir -r requirements.txt
RUN pip install --no-cache-dir grpcio-tools==1.73.1

COPY grpc-contracts/src/main/proto/speech.proto .

RUN mkdir /generated && python -m grpc_tools.protoc -I. --python_out=/generated --grpc_python_out=/generated speech.proto

FROM python:3.11-slim

WORKDIR /opt/mindtrace

ENV PYTHONUNBUFFERED=1 \
    WHISPER_CACHE=/models \
    HF_HOME=/models \
    PATH=/opt/speech/bin:$PATH

RUN groupadd --system mindtrace \
    && useradd --system --gid mindtrace --home-dir /opt/mindtrace mindtrace \
    && mkdir -p /models \
    && chown -R mindtrace:mindtrace /models

COPY --from=build /opt/speech /opt/speech
COPY --from=build /generated/ ./
COPY speech-service/server.py ./

USER mindtrace

EXPOSE 9091

ENTRYPOINT ["python", "server.py"]