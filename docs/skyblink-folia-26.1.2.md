# SkyBlink Folia 26.1.2 deployment

Verified on 2026-12-13 against the SkyBlink server `9d22d85f`.

- NexoBedrock `0.1.39` loads on Folia `26.1.2-8` with Java 25.
- The real 37.21 MiB Nexo pack glyph test converts 5,073 font mappings into 17 Bedrock glyph pages.
- Automatic server conversion finishes with one 3D item, 27 skipped items and zero conversion failures. It writes `plugins/Geyser-Spigot/packs/nexobedrock.mcpack` (18.63 MiB) and `plugins/Geyser-Spigot/custom_mappings/nexobedrock.json`.
- After a server restart, Geyser `2.12.2-b1333` reports two registered custom items; the previous startup reported one. The converter reuses its cache successfully.
- Geyser handles Java Dialogue API packets as Bedrock forms. Buttons and server-side actions use Geyser's native translator; visual parity with Java resource-pack dialogs is not available.

Current limitations: ProtocolLib is absent, so packet-level RGB name and inventory-title glyph rewriting is inactive. Optional furniture and FancyHolograms entity bridges stay disabled on Folia because their global entity scans are not region safe. A Bedrock client session has not yet been used to check visual appearance and button callbacks.
