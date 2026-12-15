# ADR 0005 — Telemetry Cardinality, Liveness vs Readiness & Opt-In Bridges

- **Status:** Accepted
- **Context:** Unbounded metric labels, reporting 100% readiness on 0 samples, or opening LAN ports by default creates operational blind spots and unnecessary attack surface.
- **Decision:** Keep metric tags strictly bounded (`FailureCause`, `SegmentType`), separate `Liveness` from source-aware `Readiness`, report em-dash (`—`) on zero samples, never bridge telemetry gaps with synthetic zeros, and keep LAN Prometheus (`:10880`), Couch Remote (`:10881`), Outbound Webhooks, Local LAN AI, and Intent Automation strictly OFF by default with independent revocable Bearer/pairing tokens.
- **Consequences:** Honest overnight diagnostics, Grafana/Home Assistant readiness on opt-in, and zero unexpected open ports out of the box.
