# Third-party notices

Wise4Chess is licensed under the GNU General Public License v3.0 or later (see `LICENSE`).
This file lists third-party code, data and artwork that ships with the app. Every addition
must be recorded here together with its source and license.

## Libraries

| Component | Source | License |
|---|---|---|
| AndroidX (Core, Activity, Lifecycle, Navigation, Compose, Material 3) | <https://developer.android.com/jetpack/androidx> | Apache-2.0 |
| Kotlin standard library, kotlinx.serialization | <https://github.com/JetBrains/kotlin>, <https://github.com/Kotlin/kotlinx.serialization> | Apache-2.0 |
| LLVM libc++ from the Android NDK, linked statically into the native engines and `libmaia.so` | <https://libcxx.llvm.org> | Apache-2.0 WITH LLVM-exception |

## Artwork

| Component | Source | License |
|---|---|---|
| Chess pieces "cburnett" by Colin M.L. Burnett (`core/ui/src/main/res/drawable/piece_*.xml`, converted from the SVG files in `tools/pieces/cburnett`) | <https://github.com/lichess-org/lila/tree/master/public/piece/cburnett> | GPL-2.0-or-later |
| Material Symbols icons (`core/ui/src/main/res/drawable/ic_*.xml`) | <https://github.com/google/material-design-icons> | Apache-2.0 |

The app icon and the sound effects (synthesised by `tools/sounds/generate.py`) are original
work for this project.

## Engines and data

| Component | Source | License |
|---|---|---|
| Stockfish 19 chess engine, built from the `third_party/stockfish` submodule and shipped as `libstockfish_lite.so` (small embedded network) and `libstockfish.so` (loads the downloaded full network) | <https://github.com/official-stockfish/Stockfish> | GPL-3.0-or-later |
| "Simple mirrored piece square features" patch by sscg13, which lets Stockfish use a small network (`engines/stockfish/patches/lite`) | <https://github.com/lichess-org/stockfish-web/tree/main/patches/sf_19_smallnet> | GPL-3.0-or-later |
| CuckooChess chess engine by Peter Österlund, with the UCI control code from DroidFish (`engines/cuckoo`, see its README) | <https://github.com/peterosterlund2/droidfish> | GPL-3.0-or-later |
| Evaluation network `nn-61e7af4bb97d.nnue` (`engines/stockfish/nets`), embedded in the engine binary | <https://tests.stockfishchess.org/nns> | CC0-1.0 |
| Chess opening names by the Lichess contributors (`app/src/main/assets/openings.tsv`, made by `tools/openings/fetch.py` from commit `48a8c0e`) | <https://github.com/lichess-org/chess-openings> | CC0-1.0 |

### Downloaded on request (not part of the app)

The app downloads these from where their authors publish them, at fixed versions checked by
SHA-256 (`app/.../data/downloads/Asset.kt`); they are never bundled or redistributed by this
project.

| Component | Source | License |
|---|---|---|
| Stockfish 19 default network `nn-1a298aa575a0.nnue` | <https://tests.stockfishchess.org/nns>, <https://github.com/official-stockfish/networks> | CC0-1.0 |
| Maia-3 networks 5M, 23M and 79M (`maia3-*.pt`) by the Computational Social Science Lab, University of Toronto | <https://huggingface.co/UofTCSSLab>, <https://github.com/CSSLab/maia3> | AGPL-3.0 |

## Algorithms

Reimplemented from their published descriptions and source; no code was copied.

| Algorithm | Source | License of the source |
|---|---|---|
| Winning chances from centipawns, move and game accuracy (`core/analysis/WinChance.kt`) | <https://github.com/lichess-org/lila> (`AccuracyPercent.scala`) | AGPL-3.0-or-later |
| Sacrifice test and the rules for "!!" and "!" moves (`core/analysis/Material.kt`, `Review.kt`) | <https://github.com/franciscoBSalgueiro/en-croissant> | GPL-3.0 |
| Maia-3 forward pass, input encoding and move indexing (`engines/maia`), written in C++ and Kotlin to compute the same function as the model definition `MAIA3Model` and its UCI wrapper; checked against the original with `tools/maia3/reference.py` | <https://github.com/CSSLab/maia3> (`maia3/models.py`, `dataset.py`, `uci.py`, commit `1e13597`) | AGPL-3.0 |

## Development tools (not shipped in the app)

| Component | Source | License |
|---|---|---|
| JUnit 4 | <https://junit.org/junit4/> | EPL-1.0 |
| kotlinx.coroutines test | <https://github.com/Kotlin/kotlinx.coroutines> | Apache-2.0 |
| Robolectric | <https://github.com/robolectric/robolectric> | MIT |
| Roborazzi | <https://github.com/takahirom/roborazzi> | Apache-2.0 |
| python-chess (generates reference data for the tests) | <https://github.com/niklasf/python-chess> | GPL-3.0-or-later |
| PyTorch and the Maia-3 code, run by `tools/maia3/reference.py` to make the reference outputs and the tiny random-weight networks in `engines/maia/src/test/resources/maia` | <https://pytorch.org>, <https://github.com/CSSLab/maia3> | BSD-3-Clause, AGPL-3.0 |
