# Tests

Tests live next to the code they exercise; run everything with:

```bash
python3 scripts/edith.py test
```

| Location | Runner |
|---|---|
| `firmware/test/test_core/` | `pio test -e native` (host, no hardware) |
| `simulator/tests/` | `pytest` |
| `android/app/src/test/` | `./gradlew testDebugUnitTest` |
| `protocol/*.json` | shared vectors consumed by all three |

See [docs/testing.md](../docs/testing.md) for coverage and the manual simulation checklist.
