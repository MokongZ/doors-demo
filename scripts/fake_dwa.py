#!/usr/bin/env python3
"""假 DWA（DOORS Web Access）OSLC 端点：用于在没有真实 DOORS 时端到端验证 OSLC connector。

模拟：rootservices → catalog（内联 ServiceProvider）→ queryBase 分页（2 页，共 5 个对象）。
"""
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlparse, parse_qs

BASE = "http://127.0.0.1:9999/dwa/rm"
NS = (
    'xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" '
    'xmlns:dcterms="http://purl.org/dc/terms/" '
    'xmlns:oslc="http://open-services.net/ns/core#" '
    'xmlns:oslc_rm="http://open-services.net/ns/rm#"'
)

ROOTSERVICES = f'''<?xml version="1.0" encoding="UTF-8"?>
<rdf:RDF {NS}>
  <oslc:ServiceProviderCatalog rdf:about="{BASE}/rootservices">
    <oslc_rm:serviceProviderCatalog rdf:resource="{BASE}/catalog"/>
  </oslc:ServiceProviderCatalog>
</rdf:RDF>'''

CATALOG = f'''<?xml version="1.0" encoding="UTF-8"?>
<rdf:RDF {NS}>
  <oslc:ServiceProviderCatalog rdf:about="{BASE}/catalog">
    <oslc:serviceProvider>
      <oslc:ServiceProvider rdf:about="{BASE}/sp/plant-a">
        <dcterms:title>DOORS Plant A</dcterms:title>
        <oslc:service>
          <oslc:Service>
            <oslc:domain rdf:resource="http://open-services.net/ns/rm#"/>
            <oslc:queryCapability>
              <oslc:QueryCapability>
                <oslc:queryBase rdf:resource="{BASE}/qc/objects"/>
              </oslc:QueryCapability>
            </oslc:queryCapability>
          </oslc:Service>
        </oslc:service>
      </oslc:ServiceProvider>
    </oslc:serviceProvider>
  </oslc:ServiceProviderCatalog>
</rdf:RDF>'''

# (absNo, title, text, priority, link_absNo)
OBJECTS = [
    (1001, "整车安全需求", "整车应满足功能安全要求。", "High", None),
    (1002, "车速告警", "车速超过 60km/h 时发出告警。", "High", 1004),
    (1003, "车道偏离告警", "偏离车道时发出告警。", "Medium", 1004),
    (1004, "告警系统", "告警子系统的父需求。", "High", None),
    (1005, "诊断需求", "支持 UDS 诊断。", "Low", None),
]


def page_xml(items, next_page):
    body = []
    for abs_no, title, text, priority, link in items:
        link_xml = (
            f'<oslc_rm:implementedBy rdf:resource="{BASE}/object/{link}"/>' if link else ""
        )
        body.append(
            f'''  <oslc_rm:Requirement rdf:about="{BASE}/object/{abs_no}">
    <dcterms:identifier>{abs_no}</dcterms:identifier>
    <dcterms:title>{title}</dcterms:title>
    <dcterms:description>{text}</dcterms:description>
    <dcterms:created>2026-01-02T03:04:05Z</dcterms:created>
    <dcterms:modified>2026-02-03T04:05:06Z</dcterms:modified>
    <oslc_rm:Priority>{priority}</oslc_rm:Priority>
    {link_xml}
    <rdf:type rdf:resource="http://open-services.net/ns/rm#Requirement"/>
  </oslc_rm:Requirement>'''
        )
    next_xml = f'<oslc:nextPage rdf:resource="{next_page}"/>' if next_page else ""
    return (
        f'<?xml version="1.0" encoding="UTF-8"?>\n<rdf:RDF {NS}>\n'
        f'  <oslc:ResponseInfo rdf:about="{BASE}/qc/objects">{next_xml}</oslc:ResponseInfo>\n'
        + "\n".join(body)
        + "\n</rdf:RDF>"
    )


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802
        parsed = urlparse(self.path)
        query = parse_qs(parsed.query)
        if parsed.path.endswith("/rootservices"):
            self.reply(ROOTSERVICES)
        elif parsed.path.endswith("/catalog"):
            self.reply(CATALOG)
        elif parsed.path.endswith("/qc/objects"):
            page = int(query.get("page", ["1"])[0])
            if page == 1:
                self.reply(page_xml(OBJECTS[:3], f"{BASE}/qc/objects?page=2"))
            else:
                self.reply(page_xml(OBJECTS[3:], None))
        else:
            self.send_error(404, "unknown path")

    def reply(self, xml):
        payload = xml.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/rdf+xml; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, fmt, *args):
        print("[fake-dwa] " + fmt % args, flush=True)


if __name__ == "__main__":
    HTTPServer(("127.0.0.1", 9999), Handler).serve_forever()
