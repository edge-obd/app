"""python -m edgetastic"""
import threading
import webbrowser

import uvicorn

ADDRESS, PORT = "127.0.0.1", 8750  # This computer only. The server has no password, so do not open it to a network.

if __name__ == "__main__":
    threading.Timer(1.5, webbrowser.open, [f"http://{ADDRESS}:{PORT}"]).start()
    uvicorn.run("edgetastic.server:app", host=ADDRESS, port=PORT)
