# SkyBlink Folia 26.1.2 deployment

## 0.1.40 candidate

The [font integration test](../README.md#development-and-tests) on Java 25 with a 384 MiB test heap read a 51,620,770-byte generated ZIP. It built a temporary Bedrock pack with the fonts and classic chest overlays, then reopened its glyph map and checked all 9,518 eligible source keys. The 17 pages contained 4,291 distinct cells. After reserving source characters and spacing advances, only **12 free characters** remained. The test used default offsets and no item entries. Its memory limit does not cover a running server or a full item conversion.

Before switching, back up the previous plugin, GUI offsets, published Geyser pack and item mappings together. Let the new plugin convert once and check the report for the remaining capacity, missing textures and item failures. Different input fonts or per-glyph offsets may change the result. If the pack no longer fits, keep the last working files and investigate the new distinct glyphs.

For future expansion, first audit which fonts actually appear in classic chest titles. An opt-in filter on chest overlays could save characters for dialog-only art while keeping all bitmap providers. It must apply to the allocator, overlay writer and cache key together. This version has no namespace exceptions.

Load the generated pack and matching item mappings in Geyser. Reconnect from Bedrock and check the inventory, chest titles and form callbacks. On a second startup check that the cache is reused. For rollback restore the saved files together. The client and server checks are pending.

## 0.1.39 baseline

Verified on 2026-12-13 against the SkyBlink server `9d22d85f`.

- NexoBedrock `0.1.39` loads on Folia `26.1.2-8` with Java 25.
- The real 37.21 MiB Nexo pack glyph test converts 5,073 font mappings into 17 Bedrock glyph pages.
- Automatic server conversion finishes with one 3D item, 27 skipped items and zero conversion failures. It writes `plugins/Geyser-Spigot/packs/nexobedrock.mcpack` (18.63 MiB) and `plugins/Geyser-Spigot/custom_mappings/nexobedrock.json`.
- After a server restart, Geyser `2.12.2-b1333` reports two registered custom items; the previous startup reported one. The converter reuses its cache successfully.
- Geyser handles Java Dialogue API packets as Bedrock forms. Buttons and server-side actions use Geyser's native translator; visual parity with Java resource-pack dialogs is not available.

Current limitations: ProtocolLib is absent, so packet-level RGB name and inventory-title glyph rewriting is inactive. Optional furniture and FancyHolograms entity bridges stay disabled on Folia because their global entity scans are not region safe. A Bedrock client session has not yet been used to check visual appearance and button callbacks.
