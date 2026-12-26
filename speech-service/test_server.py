import unittest
from types import SimpleNamespace
from unittest.mock import Mock

import grpc

from server import SpeechService, start_server
from speech_pb2 import TranscribeRequest
from speech_pb2_grpc import SpeechStub


class SpeechServiceTest(unittest.TestCase):
    def test_transcribes_audio_over_grpc_and_reuses_model(self):
        model = Mock()
        model.transcribe.return_value = ([SimpleNamespace(text=" An offset"), SimpleNamespace(text=" is a position.")], None)
        service = SpeechService(model, 1, ValueError)
        server, _, port = start_server(service, 0, 1)
        self.addCleanup(lambda: server.stop(0).wait(2))
        with grpc.insecure_channel(f"127.0.0.1:{port}") as channel:
            stub = SpeechStub(channel)
            request = TranscribeRequest(audio=b"fixture", content_type="audio/wav")
            for _ in range(2):
                self.assertEqual("An offset is a position.", stub.Transcribe(request, timeout=2).text)
            self.assertEqual(2, model.transcribe.call_count)
            self.assertEqual(b"fixture", model.transcribe.call_args.args[0].getvalue())
            with self.assertRaises(grpc.RpcError) as error:
                stub.Transcribe(TranscribeRequest(content_type="audio/wav"), timeout=2)
            self.assertEqual(grpc.StatusCode.INVALID_ARGUMENT, error.exception.code())
            service.slots.acquire()
            try:
                with self.assertRaises(grpc.RpcError) as error:
                    stub.Transcribe(request, timeout=2)
                self.assertEqual(grpc.StatusCode.RESOURCE_EXHAUSTED, error.exception.code())
            finally:
                service.slots.release()


if __name__ == "__main__":
    unittest.main()
