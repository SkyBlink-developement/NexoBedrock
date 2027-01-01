# SkyBlink · NexoBedrock

## 0.1.40 — Large bitmap font packs

- [x] Reproduce exhaustion with a synthetic collision and a generated Nexo ZIP. Check the packaged font map, spacing reservations and distinct chest artwork against their sources.
- [ ] Verify [server conversion and cache reload](docs/skyblink-folia-26.1.2.md) with the matching Nexo ZIP, offsets and Geyser files. Keep the previous deployment available until that succeeds.
- [ ] On a Bedrock client check the installed resource pack, both sizes of classic chests and Geyser forms. Record any unsupported packet translations separately from allocation failures.

Run the [font integration test](README.md#development-and-tests) again before the next font expansion. If the remaining capacity is too small, review which fonts actually supply classic chest artwork before changing their conversion.
