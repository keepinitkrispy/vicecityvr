import math, os, struct, sys, json, socket, base64, threading, time, urllib.request, urllib.parse, urllib.error
sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..', 'psvrd'))
import psvrd as P

def packet(tick, gyro_raw, accel_raw, buttons=0, prox=900):
    p = bytearray(64); p[0] = buttons
    for i, off in enumerate((16, 32)):
        struct.pack_into('<I', p, off, tick + 500 * i)
        struct.pack_into('<3h', p, off + 4, *gyro_raw); struct.pack_into('<3h', p, off + 10, *accel_raw)
    struct.pack_into('<H', p, 55, prox)
    return bytes(p)

def test_parse():
    b, s, prox = P.parse_sensor(packet(1000, (100, 200, 300), (16384, 0, 0), buttons=8, prox=1023))
    assert b == 8 and prox == 1023 and len(s) == 2
    tick, g, a = s[0]
    assert tick == 1000 and abs(g[0] - 200 * 0.00105) < 1e-9 and abs(g[1] - 100 * 0.00105) < 1e-9 and abs(g[2] + 300 * 0.00105) < 1e-9
    assert abs(a[1] - 1.0) < 1e-9 and s[1][0] == 1500
    assert P.parse_sensor(b'\0' * 63) is None
    st = bytes([0xF0, 0, 0xAA, 16, 0b011, 30, 0, 0, 5, 0xFF, 0, 1] + [0] * 8)
    assert P.parse_status(st) == {'power': 1, 'worn': 1, 'cinematic': 0, 'volume': 30, 'vr': 1}

def test_endpoints():
    # synthetic PSVR descriptor: interface 4 (IN 0x83), interface 5 (IN 0x84, OUT 0x04)
    dev = bytes([18, 1, 0, 2, 0, 0, 0, 64]) + struct.pack('<HHH', 0x054c, 0x09af, 0x100) + bytes([1, 2, 3, 1])
    ifs = b''
    for num, eps in [(4, [0x83]), (5, [0x84, 0x04])]:
        ifs += bytes([9, 4, num, 0, len(eps), 3, 0, 0, 0]) + bytes([9, 0x21, 0x11, 1, 0, 1, 0x22, 40, 0])
        for e in eps: ifs += bytes([7, 5, e, 3, 64, 0, 1])
    cfg = bytes([9, 2]) + struct.pack('<H', 9 + len(ifs)) + bytes([2, 1, 0, 0x80, 250]) + ifs
    assert P.parse_endpoints(dev + cfg) == {4: {'in': 0x83}, 5: {'in': 0x84, 'out': 0x04}}

def angle(q):  # rotation angle of quaternion
    return 2 * math.acos(min(1, abs(q[0])))

def test_tilt_converges():
    f = P.Fusion(); f.calibrated = True
    f.q = P.qnorm((math.cos(0.2), math.sin(0.2), 0, 0))    # start 23 degrees pitched wrongly; headset is level
    tick = 0
    for _ in range(10000):                                 # 10 s at 1 kHz
        tick += 1000; f.feed(tick & 0xFFFFFF, (0, 0, 0), (0, 1.0, 0))
    assert angle(f.q) < math.radians(0.3), math.degrees(angle(f.q))

def test_yaw_integrates():
    f = P.Fusion(); f.calibrated = True; tick = 0
    for _ in range(1000):                                  # 1 s of 90 deg/s about +Y
        tick += 1000; f.feed(tick, (0, math.pi / 2, 0), (0, 1.0, 0))
    fwd = P.qrot(f.q, (0, 0, -1)); yaw = math.degrees(math.atan2(-fwd[0], -fwd[2]))
    assert abs(abs(yaw) - 90) < 2, yaw

def test_bias_learned():
    f = P.Fusion(); tick = 0
    for _ in range(1600):
        tick += 1000; f.feed(tick, (0.01, -0.02, 0.005), (0, 1.0, 0))
    assert f.calibrated and abs(f.bias[1] + 0.02) < 1e-3

def test_server():
    sys.argv = ['psvrd', '--fake', '--port', '8799', '--hz', '50']
    threading.Thread(target=P.main, daemon=True).start(); time.sleep(0.8)
    st = json.loads(urllib.request.urlopen('http://127.0.0.1:8799/api/status').read())
    assert st['source'] == 'fake'
    page = urllib.request.urlopen('http://127.0.0.1:8799/').read()
    assert b'PSVR' in page
    try: urllib.request.urlopen('http://127.0.0.1:8799/../../etc/passwd'); assert False
    except urllib.error.HTTPError as e: assert e.code == 404
    req = urllib.request.Request('http://127.0.0.1:8799/calibration.json', data=b'{"eyes":[1]}', method='POST',
                                 headers={'Content-Type': 'application/json'})
    assert urllib.request.urlopen(req).read() == b'ok'
    assert json.loads(urllib.request.urlopen('http://127.0.0.1:8799/calibration.json').read()) == {'eyes': [1]}
    s = socket.create_connection(('127.0.0.1', 8799))
    key = base64.b64encode(os.urandom(16)).decode()
    s.sendall(f'GET /ws HTTP/1.1\r\nHost: 127.0.0.1:8799\r\nOrigin: http://127.0.0.1:8799\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n'.encode())
    s.settimeout(3); buf = b''
    while b'\r\n\r\n' not in buf: buf += s.recv(4096)
    assert b'101' in buf.split(b'\r\n')[0]
    msgs = []; rest = buf.split(b'\r\n\r\n', 1)[1]
    c = P.WSClient(s); c._recv_exact = (lambda orig: (lambda n: _take(n)))(None)
    data = [rest]
    def _take(n):
        while len(data[0]) < n: data[0] += s.recv(4096)
        out, data[0] = data[0][:n], data[0][n:]; return out
    for _ in range(5): msgs.append(json.loads(c.recv()))
    types = [m['type'] for m in msgs]
    assert types[0] == 'hello' and 'pose' in types, types
    pose = [m for m in msgs if m['type'] == 'pose'][0]
    assert len(pose['q']) == 4 and pose['cal'] is True

def _status(url, method='GET', headers=None, data=None):
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    try: return urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req, timeout=5).status
    except urllib.error.HTTPError as e: return e.code

def _ws_handshake(port, origin):
    s = socket.create_connection(('127.0.0.1', port)); key = base64.b64encode(os.urandom(16)).decode()
    s.sendall(f'GET /ws HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nOrigin: {origin}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
              f'Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n'.encode())
    s.settimeout(3); line = s.recv(4096).split(b'\r\n')[0]; s.close(); return line

def test_cross_site_blocked():
    # runs after test_server (same daemon on 8799)
    base = 'http://127.0.0.1:8799'
    assert _status(base + '/api/status', headers={'Host': 'attacker.example:8799'}) == 403          # DNS rebinding
    assert b'403' in _ws_handshake(8799, 'https://attacker.example')                                 # cross-site socket
    assert b'101' in _ws_handshake(8799, 'http://localhost:8799')
    cal = b'{"eyes":[]}'
    assert _status(base + '/calibration.json', 'POST', {'Content-Type': 'text/plain'}, cal) == 415    # CORS simple request
    assert _status(base + '/calibration.json', 'POST', {'Content-Type': 'application/json', 'Origin': 'https://attacker.example'}, cal) == 403

def test_proxy_restricted():
    base = 'http://127.0.0.1:8799/proxy?u='
    q = lambda u: base + urllib.parse.quote(u, safe='')
    assert _status(q('file://127.0.0.1/etc/hostname')) == 400
    assert _status(q('ftp://127.0.0.1:8799/')) == 400
    assert _status(q('http://8.8.8.8/')) == 403
    assert _status(q('http://127.0.0.1:1/')) == 502
    # an HTML page or SVG from a local source must come back as inert bytes, not as a document of this origin
    import http.server
    class H(http.server.BaseHTTPRequestHandler):
        def log_message(self, *a): pass
        def do_GET(self):
            t = 'image/svg+xml' if self.path.endswith('.svg') else 'text/html'
            self.send_response(200); self.send_header('Content-Type', t); self.end_headers(); self.wfile.write(b'<svg/>')
    srv = http.server.HTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
    for path in ('/x.html', '/x.svg'):
        r = urllib.request.build_opener(urllib.request.ProxyHandler({})).open(q(f'http://127.0.0.1:{srv.server_port}{path}'), timeout=5)
        assert r.headers['Content-Type'] == 'application/octet-stream' and 'sandbox' in r.headers['Content-Security-Policy'], path
    srv.shutdown()

def test_slow_turn_not_absorbed():
    f = P.Fusion(); tick = 0
    for _ in range(2000): tick += 1000; f.feed(tick & 0xFFFFFF, (0, 0, 0), (0, 1.0, 0))
    for _ in range(30000): tick += 1000; f.feed(tick & 0xFFFFFF, (0, 0.04, 0), (0, 1.0, 0))   # 2.3 deg/s for 30 s
    fwd = P.qrot(f.q, (0, 0, -1)); yaw = math.degrees(math.atan2(-fwd[0], -fwd[2]))
    assert abs(abs(yaw) - math.degrees(1.2)) < 3, yaw

def test_pose_rate_lowpassed():
    f = P.Fusion(); f.calibrated = True; tick = 0; peak = 0.0
    for i in range(2000):                                   # 110 Hz, 3-LSB vibration
        tick += 1000; f.feed(tick, (3 * P.GYRO_SCALE * math.sin(2 * math.pi * 110 * i / 1000), 0, 0), (0, 1.0, 0))
        if i > 500: peak = max(peak, abs(f.w_lp[0]))
    assert peak < 0.1 * 3 * P.GYRO_SCALE, peak               # at least 20 dB down before it leaves the process

def test_headset_commands_rate_limited():
    h = P.Hub(); sent = []
    class U:
        def send(self, c, v): sent.append((c, v)); h.status['power' if c == 0x17 else 'vr'] = v; return True
    h.usb = U()
    for i in range(50): h.command('power_off' if i % 2 else 'power_on')
    assert len(sent) == 1, sent

def test_silent_client_does_not_block_others():
    a, b = socket.socketpair(); c, d = socket.socketpair()
    a.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 4096); b.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
    silent, live = P.WSClient(a), P.WSClient(c)              # nobody ever reads from b
    h = P.Hub(); h.clients = {silent, live}; got = [0]
    def reader():
        d.settimeout(1)
        try:
            while True:
                n = len(d.recv(1 << 20))
                if not n: break
                got[0] += n
        except OSError: pass
    t = threading.Thread(target=reader, daemon=True); t.start()
    for i in range(3000):                                     # 3000 frames of 204 bytes (4-byte header), faster than real pose rate
        h.broadcast('x' * 200); time.sleep(0.0005)
    t.join(3)
    assert got[0] == 3000 * 204, got[0]                       # the live client got every frame
    assert not silent.alive and silent not in h.clients       # the silent one was dropped, not waited on

def test_recal_keeps_bias_and_bad_bias_heals():
    f = P.Fusion(); tick = 0
    for _ in range(2000): tick += 1000; f.feed(tick & 0xFFFFFF, (0, 0.02, 0), (0, 1.0, 0))     # true bias 0.02
    f.reset(keep_bias=True)
    for _ in range(2000): tick += 1000; f.feed(tick & 0xFFFFFF, (0, 0.06, 0), (0, 1.0, 0))     # recal while turning
    assert f.calibrated and abs(f.bias[1] - 0.02) < 1e-3, f.bias                              # the turn was not learned
    g = P.Fusion(); tick = 0
    for _ in range(2000): tick += 1000; g.feed(tick & 0xFFFFFF, (0, 0.04, 0), (0, 1.0, 0))     # startup while turning
    for _ in range(45000): tick += 1000; g.feed(tick & 0xFFFFFF, (0, 0.0, 0), (0, 1.0, 0))     # then still
    assert abs(g.bias[1]) < 0.002, g.bias                                                     # healed, not permanent
    h = P.Fusion(); h.worn = False; tick = 0
    for _ in range(2000): tick += 1000; h.feed(tick & 0xFFFFFF, (0, 0.04, 0), (0, 1.0, 0))
    for _ in range(8000): tick += 1000; h.feed(tick & 0xFFFFFF, (0, 0.0, 0), (0, 1.0, 0))
    assert abs(h.bias[1]) < 0.002, h.bias                                                     # off the head: heals in seconds

def test_recenter_rate_limited():
    h = P.Hub()
    assert h.recenter_limited() and not h.recenter_limited()

def test_proxy_needs_same_site():
    base = 'http://127.0.0.1:8799/proxy?u=' + urllib.parse.quote('http://127.0.0.1:1/', safe='')
    assert _status(base, headers={'Sec-Fetch-Site': 'cross-site'}) == 403                    # <img> from another site
    assert _status(base, headers={'Sec-Fetch-Site': 'same-origin'}) == 502
    assert _status('http://127.0.0.1:8799/proxy?u=' + urllib.parse.quote('http://127.0.0.1:8799/', safe='')) == 400   # itself

if __name__ == '__main__':
    import tempfile
    tmp = os.path.join(tempfile.gettempdir(), 'psvrtest')      # Termux has no /tmp
    os.environ['HOME'] = tmp; P.STATE = os.path.join(tmp, '.config', 'psvr-control')
    for name, fn in list(globals().items()):
        if name.startswith('test_'):
            try: fn(); print('PASS', name)
            except AssertionError as e: print('FAIL', name, e)
