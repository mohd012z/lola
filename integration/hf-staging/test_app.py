import unittest
from unittest.mock import patch
import app
class Test(unittest.TestCase):
    def test_route(self):
        self.assertEqual(app.role_for("auto",[{"role":"user","content":"debug Kotlin code"}]),"code")
        self.assertEqual(app.role_for("auto",[{"role":"user","content":"hello"}]),"chat")
    def test_limits(self):
        for data in [{},{"stream":True},{"messages":[{"role":"tool","content":"x"}]},{"messages":[{"role":"user","content":"x"*6001}]}]:
            with self.assertRaises(ValueError): app.validate(data)
    def test_unknown_model(self):
        with self.assertRaises(ValueError): app.validate({"model":"unknown","messages":[{"role":"user","content":"hi"}]})
    def test_inference_contract(self):
        with patch("app.load_model") as load:
            load.return_value.create_chat_completion.return_value={"choices":[{"message":{"content":"test"}}]}
            self.assertEqual(app.infer({"model":"code","messages":[{"role":"user","content":"hi"}]})["model"],"code")
    def test_stream_framing_and_end_marker(self):
        frames=[]
        app.write_sse(frames.append,iter([
            {"choices":[{"delta":{"content":"hello"},"finish_reason":None}]},
            {"choices":[{"delta":{"content":" world"},"finish_reason":None}]},
            {"choices":[{"delta":{},"finish_reason":"stop"}]}
        ]),"chat")
        self.assertIn(b"hello",frames[0])
        self.assertEqual(frames[-1],b"data: [DONE]\n\n")
        self.assertEqual(len(frames),4)
    def test_incomplete_stream_has_no_done(self):
        frames=[]
        with self.assertRaises(RuntimeError):
            app.write_sse(frames.append,iter([{"choices":[{"delta":{"content":"partial"}}]}]),"code")
        self.assertEqual(len(frames),1)
        self.assertNotIn(b"[DONE]",b"".join(frames))
    def test_stream_request_validation(self):
        role,_,n=app.validate({"stream":True,"messages":[{"role":"user","content":"hi"}]})
        self.assertEqual(role,"chat")
        self.assertEqual(n,256)
        for bad in ("yes",1,None):
            with self.assertRaises(ValueError):
                app.validate({"stream":bad,"messages":[{"role":"user","content":"hi"}]})
    def test_busy(self):
        with app.LOCK:
            with self.assertRaises(BlockingIOError): app.infer({"messages":[{"role":"user","content":"hi"}]})
if __name__=="__main__": unittest.main()
