import io
import os
import signal
import sys
import threading
from concurrent.futures import ThreadPoolExecutor

import grpc
from grpc_health.v1 import health, health_pb2, health_pb2_grpc

import speech_pb2
import speech_pb2_grpc

MAX_AUDIO_BYTES = 20 * 1024 * 1024
SERVICE_NAME = speech_pb2.DESCRIPTOR.services_by_name["Speech"].full_name


class SpeechService(speech_pb2_grpc.SpeechServicer):
    def __init__(self, model, parallelism, audio_error):
        self.model = model
        self.slots = threading.BoundedSemaphore(parallelism)
        self.idle = threading.Event()
        self.idle.set()
        self.lock = threading.Lock()
        self.active = 0
        self.audio_error = audio_error

    def Transcribe(self, request, context):
        if not request.audio or len(request.audio) > MAX_AUDIO_BYTES:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid audio size")
        if not request.content_type.lower().startswith("audio/"):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Expected an audio content type")
        if not self.slots.acquire(blocking=False):
            context.abort(grpc.StatusCode.RESOURCE_EXHAUSTED, "Transcription capacity exhausted")
        with self.lock:
            self.active += 1
            self.idle.clear()
        try:
            segments, _ = self.model.transcribe(io.BytesIO(request.audio), beam_size=1, vad_filter=True)
            parts = []
            for segment in segments:
                if not context.is_active():
                    return speech_pb2.TranscribeReply()
                parts.append(segment.text)
            text = "".join(parts).strip()
            if not text or len(text) > 30_000:
                context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Audio must contain a supported spoken answer")
            return speech_pb2.TranscribeReply(text=text)
        except self.audio_error:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid or unsupported audio")
        finally:
            with self.lock:
                self.active -= 1
                if self.active == 0:
                    self.idle.set()
            self.slots.release()


def start_server(service, port, parallelism):
    executor = ThreadPoolExecutor(max_workers=parallelism + 2)
    server = grpc.server(executor, options=[("grpc.max_receive_message_length", MAX_AUDIO_BYTES + 4096)])
    speech_pb2_grpc.add_SpeechServicer_to_server(service, server)
    health_service = health.HealthServicer()
    health_pb2_grpc.add_HealthServicer_to_server(health_service, server)
    health_service.set(SERVICE_NAME, health_pb2.HealthCheckResponse.SERVING)
    bound_port = server.add_insecure_port(f"[::]:{port}")
    server.start()
    return server, health_service, bound_port


def main():
    port = int(os.getenv("SPEECH_PORT", "9091"))
    if sys.argv[1:] == ["healthcheck"]:
        with grpc.insecure_channel(f"127.0.0.1:{port}") as channel:
            reply = health_pb2_grpc.HealthStub(channel).Check(
                health_pb2.HealthCheckRequest(service=SERVICE_NAME), timeout=2
            )
            if reply.status != health_pb2.HealthCheckResponse.SERVING:
                raise SystemExit(1)
        return

    from av.error import FFmpegError
    from faster_whisper import WhisperModel

    parallelism = int(os.getenv("WHISPER_PARALLELISM", "1"))
    if not 1 <= parallelism <= 4:
        raise ValueError("WHISPER_PARALLELISM must be between 1 and 4")

    stop_requested = threading.Event()

    def stop(_signal, _frame):
        stop_requested.set()

    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    model = WhisperModel(
        os.getenv("WHISPER_MODEL", "base"),
        device="cpu",
        compute_type="int8",
        download_root=os.getenv("WHISPER_CACHE", "/models"),
        num_workers=parallelism,
    )
    if stop_requested.is_set():
        return
    service = SpeechService(model, parallelism, FFmpegError)
    server, health_service, _ = start_server(service, port, parallelism)
    stop_requested.wait()
    health_service.enter_graceful_shutdown()
    server.stop(15).wait(16)
    if not service.idle.wait(1):
        os._exit(0)


if __name__ == "__main__":
    main()
