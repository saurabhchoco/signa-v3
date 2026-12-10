#!/usr/bin/env python3
"""Debug only (task M2.1 §3, option B): lets the glasses reach the app running in the Android emulator.

    glasses --Wi-Fi--> Mac:8765 (this relay) --> 127.0.0.1:18766 --emulator redir--> emulator:8765 (app)

Setup:
    adb emu redir add tcp:18766:8765      (the emulator's own port redirect)
    python3 tools/glasses_relay.py

Don't use `adb forward` for this: measured 2026-12-10, it buffered about 1 s of video and the app
received 1-2 fps while the glasses sent 15.
and in firmware/glasses/include/secrets.h:  #define APP_HOST "<this Mac's IP on the hotspot>"

Plain TCP byte copy; it does not look at or change the protocol. Stop with Ctrl+C.
"""
import socket, sys, threading

LISTEN = ("0.0.0.0", 8765)
TARGET = ("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 18766)

def pipe(src, dst, label):
    total = 0
    try:
        while True:
            data = src.recv(16384)
            if not data:
                break
            dst.sendall(data)
            total += len(data)
    except OSError:
        pass
    finally:
        for s in (src, dst):
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        print(f"  {label} closed after {total} bytes", flush=True)

def main():
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(LISTEN)
    srv.listen(4)
    print(f"relay {LISTEN[0]}:{LISTEN[1]} -> {TARGET[0]}:{TARGET[1]}", flush=True)
    while True:
        client, addr = srv.accept()
        try:
            upstream = socket.create_connection(TARGET, timeout=3)
        except OSError as e:
            print(f"glasses {addr[0]} connected, but the app isn't reachable ({e}); is adb forward set up?", flush=True)
            client.close()
            continue
        upstream.settimeout(None)
        for s in (client, upstream):
            s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            # Small buffers: if the emulator side is slow, back-pressure reaches the glasses (which then
            # drop frames, latest wins) instead of frames piling up here and arriving late.
            s.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 16384)
            s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 16384)
        print(f"glasses {addr[0]} connected", flush=True)
        threading.Thread(target=pipe, args=(client, upstream, "glasses->app"), daemon=True).start()
        threading.Thread(target=pipe, args=(upstream, client, "app->glasses"), daemon=True).start()

if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(0)
