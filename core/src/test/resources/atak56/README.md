Packets ATAK CIV 5.6.0.12 (Samsung SM-X133) put on the mesh SA group on 2026-11-28, captured by
`tools/interop/cot_capture.py`. Each is one UDP payload exactly as sent: TAK Protocol v1 mesh framing
(0xBF 0x01 0xBF) around a protobuf TakMessage. The expected values in TakGraphicsTest are what ATAK's own
details pane and readouts showed for the same item, so the tests check our reading against ATAK's.

`route.xml` is different: the CoT XML ATAK sent over TCP to a direct contact on 2026-11-28 when it
sent back a route TAS II had sent it (Route 1, four points), captured the same way with `--tcp`. ATAK's map
labelled its points Route 1 SP, CP1, CP2 and VDO.
