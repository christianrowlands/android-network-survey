# Firmware signing fixture

A copy of `test/fixtures/firmware-signing/` from the network-survey-esp32
repository at commit `d601523` ("Sign firmware releases with ML-DSA-87 as well
as Ed25519"): real `scripts/sign_release.py` output over two synthetic app
images, signed with that repository's DEV / TEST ONLY key pair. The app never
trusts the dev pair; `FirmwareSigningFixtureTest` defines its public keys in
test code only, and checks that the app's verifier accepts exactly what the
release tooling writes.

ML-DSA-87 contexts: `ns-scout-firmware-manifest-v1` for the manifest,
`ns-scout-firmware-image-v1` for the images. Ed25519 has no context.

| File | SHA-256 |
|---|---|
| `firmware-manifest.json` | `ee3455ff677f3a34f656bfd93d709d3c22c10867ac05fea294d437e547ef5cd0` |
| `firmware-manifest.json.mldsa87.sig` | `d39e1445b006933aef67c7f6a78db449f2b60814c53a3bb6aa3bcee114e2300c` |
| `firmware-manifest.json.sig` | `9303dbf07c0382fe8f9907300e8c30f063336e096cd59faa5947b6c1db317ea6` |
| `network-survey-board-esp32c3-devkitm1-0.1.0.bin` | `7c54bfc54a13947cf12795c9321d60872e8ff209f7cf6cdb68c3ce57046e560c` |
| `network-survey-board-esp32c3-devkitm1-0.1.0.bin.mldsa87.sig` | `31c97fbaaa63d371bd4f8a54482858529cf28f8f410341e5539bf3eee9e2b97f` |
| `network-survey-board-esp32c3-devkitm1-0.1.0.bin.sig` | `bf0c6e2d21500841f2f65bf39eec42f9e540a831821b591a28f6620d30490ed9` |
| `network-survey-board-esp32c5-devkitc1-0.1.0.bin` | `74cc0b741c921c651c145809f40366c04f41c257711890b4d3ca3d073803b733` |
| `network-survey-board-esp32c5-devkitc1-0.1.0.bin.mldsa87.sig` | `61721766046ebac3e48464231071a0bb280cdd4b5e86aa856aec51abce4d7858` |
| `network-survey-board-esp32c5-devkitc1-0.1.0.bin.sig` | `d021fa44dc80c4b947599eb158505a885cafb425c6dda27ae9d8cfe985138500` |

ML-DSA-87 signing is randomized, so a regenerated fixture has new
`.mldsa87.sig` files. To update, copy the data files (not the README) from the
firmware repository again and replace the hashes here and in the test.
