# Vendored mobile v1 contract fixtures

`mobile-v1/` is a byte-identical copy of `docs/api/fixtures/mobile-v1/` in `EzraGubbay/quire`, including `INDEX.json`,
which lists every fixture with its sha256.

- Never hand-edit these files. Refresh them with `scripts/sync-contract.sh <quire-ref>`, which verifies every file
  against `INDEX.json` and replaces the directory exactly.
- `CONTRACT_SHA` is the sha256 of `mobile-v1/INDEX.json`. `CONTRACT_SOURCE` is the quire commit the files came from.
- The tests that bind this directory are `ContractIndexTest` (files match `INDEX.json` and `CONTRACT_SHA`) and
  `ContractStrictDecodeTest` (every fixture decodes strictly into the DTO the app uses). The CI job `contract-drift`
  compares `CONTRACT_SHA` with quire `main`.

The contract itself is described by `docs/api/CONTRACT.md` in the server repository.
