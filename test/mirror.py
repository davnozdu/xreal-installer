#!/usr/bin/env python3
"""Tiny stand-in for github.com releases, for the end-to-end test.

  mirror/<owner>/<repo>/LATEST                          -> tag served as "latest"
  mirror/<owner>/<repo>/releases/download/<tag>/<file>  -> release assets

GET /<o>/<r>/releases/latest answers 302 to .../releases/tag/<tag> exactly like
GitHub (or to .../releases when the repo has no release); downloads are plain files.
"""
import http.server, os, sys
ROOT = os.path.abspath(sys.argv[1]); PORT = int(sys.argv[2])

class H(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k): super().__init__(*a, directory=ROOT, **k)
    def do_GET(self):
        p = self.path.split('?')[0].strip('/').split('/')
        if len(p) == 4 and p[2:] == ['releases', 'latest']:
            f = os.path.join(ROOT, p[0], p[1], 'LATEST')
            host = self.headers.get('Host')
            loc = f'http://{host}/{p[0]}/{p[1]}/releases'
            if os.path.isfile(f):
                loc += '/tag/' + open(f).read().strip()
            self.send_response(302); self.send_header('Location', loc); self.send_header('Content-Length', '0'); self.end_headers(); return
        return super().do_GET()
    def do_HEAD(self): return self.do_GET()

http.server.ThreadingHTTPServer(('0.0.0.0', PORT), H).serve_forever()
