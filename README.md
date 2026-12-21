# DOORS 9.6 Integration Demo

A standalone Spring Boot demo service for integrating with **IBM Rational DOORS Classic 9.6** (DXL batch export & OSLC/DWA), parsing exported TSV snapshots, persisting DOORS data, and inspecting requirements/attributes/links/baselines/views in a built-in web UI.

> Out-of-the-box ready: defaults to embedded **H2 (PostgreSQL compatibility mode)** so you can run `mvn spring-boot:run` with zero external database setup. Switch to PostgreSQL via environment variables for production/PoC deployments.

## Features

- **DXL Batch Export Pipeline**:
  - Unattended DXL script runner (`run_dxl.ps1` / `run.bat`) with artifact-activity completion detection (handles DOORS 9.6 `doors.exe -b` not exiting on its own)
  - Full-database, single-module, and view-scoped export templates (`enumerate_scope.dxl`, `export_scope.dxl`, `export_snapshot.dxl`)
  - 24 DXL capability probes (`src/main/resources/dxl/probe/`)
  - Automatic script rendering to GBK + CRLF on startup (`DxlScriptInstaller`)
- **OSLC / DWA Connector**:
  - Rootservices discovery, RDF/XML parsing, pagination, and resource mapping (`com.eda.connector.doors.oslc`)
  - Local mock DWA server for testing (`scripts/fake_dwa.py`)
- **Cross-Machine PoC Workflow**:
  - Zip snapshot upload (`POST /api/drop`, with zip-slip protection) + automatic ingestion & diff
  - Optional reverse-polling agent channel (`/api/agent/*`, controlled by `eda.debug-endpoints.enabled`)
- **Built-in Web Viewer & REST API**:
  - Open `http://localhost:8090` after startup to browse snapshots, modules, objects, custom attributes, in/out links, baselines, and views.
  - Stable addressing via `GET /api/doors/objects/by-abs?snapshotId=&module=&absNo=`.
- **Self-Contained PoC Bundle**:
  - `mvn package` builds `target/eda-poc.zip` containing the executable fat jar, Windows/Linux scripts, and config templates.

## Quick Start

### Prerequisites
- Java 17+
- Maven 3.8+
- *(Optional)* IBM Rational DOORS 9.6 client on Windows for live DXL export

### Run Locally (H2, zero config)

```bash
mvn spring-boot:run
```

Then open [http://localhost:8090](http://localhost:8090).

### Run with PostgreSQL

```bash
EDA_DB_URL="jdbc:postgresql://127.0.0.1:5432/doors_demo" \
EDA_DB_DRIVER=org.postgresql.Driver \
EDA_DB_USER=postgres \
EDA_DB_PASSWORD=your_password \
  mvn spring-boot:run
```

### Run Tests

```bash
mvn test
```

All tests are self-contained (H2 PostgreSQL mode + real DOORS 9.6 export fixtures in `src/test/resources/fixtures/doors/`). To run the same test suite against a real PostgreSQL instance:

```bash
EDA_TEST_DB_URL="jdbc:postgresql://127.0.0.1:5432/doors_demo_test" \
EDA_TEST_DB_DRIVER=org.postgresql.Driver \
EDA_TEST_DB_USER=postgres \
EDA_TEST_DB_PASSWORD=your_password \
  mvn test
```

### Build PoC Deployment Package

```bash
mvn package
# Outputs target/doors-demo-0.1.0-SNAPSHOT.jar and target/eda-poc.zip
```

## Key REST Endpoints

| Method | Path | Description |
|--------|------|-------------|
| `POST` | `/api/drop` | Upload exported snapshot `.zip` (auto-triggers ingestion) |
| `POST` | `/api/extractions` | Submit an extraction run |
| `GET` | `/api/extractions/{id}` | Query extraction run status & diff stats |
| `POST` | `/api/extractions/{id}/replay` | Replay a failed run from its stored snapshot |
| `GET` | `/api/doors/snapshots` | List ingested snapshots |
| `GET` | `/api/doors/objects` | Paginated search (`snapshotId`, `module`, `keyword`, `deleted`, `modified`) |
| `GET` | `/api/doors/objects/by-abs` | Lookup object by stable key (`snapshotId`, `module`, `absNo`) |
| `GET` | `/api/doors/modules` · `/baselines` · `/views` · `/stats` | Module metadata and snapshot statistics |
| `POST` | `/api/acquisitions` | Manually trigger acquisition (`LOCAL` or `AGENT`) |

## Project Layout

```text
├── src/main/java/com/eda/      # Spring Boot service, DXL/OSLC connectors, TSV parser, REST API
├── src/main/resources/dxl/     # DXL templates, PowerShell/bat runners, 24 DXL probes
├── src/main/resources/static/  # Built-in DOORS data viewer UI
├── src/test/resources/fixtures/doors/ # Real DOORS 9.6 export fixtures
├── deploy/poc/                 # Windows & Linux PoC launcher scripts & config templates
├── samples/                    # Synthetic snapshot sample
├── scripts/                    # fake_dwa.py & Windows asset encoding checker
└── spec/                       # DOORS data model & DXL engineering notes
```
