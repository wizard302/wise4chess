#!/usr/bin/env python3
"""Reference outputs of Maia-3, computed by its own PyTorch code, for the app's tests.

The app runs Maia-3 with its own C++ code. These files let the tests check that code
against the original model: the input features of each position, the value logits and the
policy logit of every legal move.

Needs a virtual environment with torch (CPU is enough), chess and numpy, and a checkout of
https://github.com/CSSLab/maia3 (AGPL-3.0; used here as a tool, nothing of it is copied):

    git clone https://github.com/CSSLab/maia3 /path/to/maia3
    git -C /path/to/maia3 checkout 1e13597c42d4858b7cfd7cfdae01e297263364b2

Tiny models with random weights, for the tests that run everywhere (no AGPL weights in them):

    python tools/maia3/reference.py tiny --maia3 /path/to/maia3 \\
        --out engines/maia/src/test/resources/maia

The real networks, for the test that runs only when the weights are at hand:

    python tools/maia3/reference.py real --maia3 /path/to/maia3 \\
        --checkpoint maia3-5m.pt --model maia3-5m \\
        --out engines/maia/src/test/resources/maia/maia3-5m.json
"""
import argparse
import json
import sys
from collections import deque
from pathlib import Path
from types import SimpleNamespace

# Positions that touch every part of the encoding: both sides to move, short and full
# history, castling, en passant, promotions with and without capture, ratings out of range.
CASES = [
    {"start": "startpos", "moves": [], "self": 1500, "oppo": 1500},
    {"start": "startpos", "moves": ["e2e4"], "self": 1100, "oppo": 1100},
    {"start": "startpos", "moves": "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6 e1g1 f8e7 f1e1 b7b5 a4b3".split(),
     "self": 1900, "oppo": 1700},
    {"start": "startpos", "moves": "d2d4 d7d5 c2c4 e7e6 b1c3 g8f6 c1g5 f8e7 e2e3 e8g8 g1f3".split(),
     "self": 600, "oppo": 2600},
    {"start": "r3k2r/pppq1ppp/2npbn2/2b1p3/2B1P3/2NPBN2/PPPQ1PPP/R3K2R w KQkq - 6 8", "moves": [],
     "self": 2400, "oppo": 2400},
    {"start": "r3k2r/pppq1ppp/2npbn2/2b1p3/2B1P3/2NPBN2/PPPQ1PPP/R3K2R w KQkq - 6 8", "moves": ["e1c1"],
     "self": 1300, "oppo": 1500},
    {"start": "startpos", "moves": "e2e4 g8f6 e4e5 d7d5".split(), "self": 1500, "oppo": 1500},
    {"start": "r1n1k3/1P4P1/8/8/8/8/1p4p1/R1N1K3 w Q - 0 1", "moves": [], "self": 800, "oppo": 900},
    {"start": "r1n1k3/1P4P1/8/8/8/8/1p4p1/R1N1K3 w Q - 0 1", "moves": ["e1d2"], "self": 0, "oppo": 6000},
    {"start": "8/8/4k3/8/2pP4/8/4K3/8 b - d3 0 1", "moves": [], "self": 5000, "oppo": -100},
]

TINY = {
    # GAB from the mean of the squares, as in the 3M and 5M networks.
    "tiny-mean": {"dim_vit": 32, "num_heads": 4, "head_hid_dim": 24, "dim_emb": 16, "num_blocks": 2,
                  "gab_gen_size": 8, "gab_per_square_dim": 0, "gab_intermediate_dim": 16, "seed": 1},
    # GAB from a projection of every square, as in the 23M and 79M networks.
    "tiny-squares": {"dim_vit": 48, "num_heads": 6, "head_hid_dim": 32, "dim_emb": 8, "num_blocks": 3,
                     "gab_gen_size": 8, "gab_per_square_dim": 4, "gab_intermediate_dim": 12, "seed": 2},
}

BASE = {"history": 8, "use_padding": True, "include_time_info": False, "mlp_ratio": 2.0, "dropout": 0.0,
        "use_gab": True, "use_relative_bias": False, "use_absolute_pe": False, "use_rms_norm": True,
        "omit_qkv_biases": True, "activation": "gelu"}


def board_after(chess, case):
    board = chess.Board() if case["start"] == "startpos" else chess.Board(case["start"])
    boards = [board.copy()]
    for uci in case["moves"]:
        move = chess.Move.from_uci(uci)
        assert move in board.legal_moves, (case, uci)
        board.push(move)
        boards.append(board.copy())
    return board, boards


def evaluate(torch, chess, maia, model, cfg, case):
    dataset, utils = maia["dataset"], maia["utils"]
    board, boards = board_after(chess, case)
    history = deque((dataset.tokenize_board(b) for b in boards), maxlen=cfg.history)
    tokens = dataset.get_historical_tokens(history, cfg, base=0.0, inc=0.0, clk_left_before=0.0, clk_ponder=0.0)
    features = torch.nonzero(tokens[:, :12 * cfg.history].reshape(-1)).flatten().tolist()
    with torch.no_grad():
        logits, value, _ = model(tokens.unsqueeze(0), torch.tensor([case["self"]]), torch.tensor([case["oppo"]]))
    index = {m: i for i, m in enumerate(utils.get_all_possible_moves())}
    legal = {}
    for move in board.legal_moves:
        uci = move.uci() if board.turn == chess.WHITE else utils.mirror_move(move.uci())
        legal[move.uci()] = round(float(logits[0, index[uci]]), 6)
    return {
        "start": case["start"], "moves": case["moves"], "selfElo": case["self"], "oppoElo": case["oppo"],
        "features": features,
        "wdl": [round(float(v), 6) for v in value[0]],
        "legal": legal,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("kind", choices=["tiny", "real"])
    parser.add_argument("--maia3", required=True, help="checkout of CSSLab/maia3")
    parser.add_argument("--checkpoint", help="the .pt file (real)")
    parser.add_argument("--model", help="maia3-5m, maia3-23m or maia3-79m (real)")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    sys.path.insert(0, args.maia3)
    import chess
    import torch
    from maia3 import dataset, models, utils
    from maia3.model_registry import MODEL_SPECS
    maia = {"dataset": dataset, "utils": utils}
    torch.set_grad_enabled(False)

    if args.kind == "tiny":
        out = Path(args.out)
        out.mkdir(parents=True, exist_ok=True)
        for name, spec in TINY.items():
            torch.manual_seed(spec["seed"])
            cfg = SimpleNamespace(**BASE, **{k: v for k, v in spec.items() if k != "seed"})
            model = models.MAIA3Model(cfg).eval()
            # Default initialisation leaves norms at one and biases at zero; noise makes sure
            # every weight matters, so a weight read from the wrong place shows.
            for parameter in model.parameters():
                parameter.add_(0.2 * torch.randn_like(parameter))
            torch.save(model.state_dict(), out / f"{name}.pt")
            cases = [evaluate(torch, chess, maia, model, cfg, case) for case in CASES]
            (out / f"{name}.json").write_text(json.dumps({"model": name, "cases": cases}, indent=1) + "\n")
    else:
        spec = next(s for s in MODEL_SPECS if s.name == args.model)
        cfg = SimpleNamespace(**spec.config)
        model = models.MAIA3Model(cfg)
        state = torch.load(args.checkpoint, map_location="cpu", weights_only=True)
        state = {k.replace("smolgen", "gab"): v for k, v in state.items()}
        missing, unexpected = model.load_state_dict(state, strict=False)
        assert not missing and not unexpected, (missing, unexpected)
        model.eval()
        cases = [evaluate(torch, chess, maia, model, cfg, case) for case in CASES]
        Path(args.out).write_text(json.dumps({"model": args.model, "cases": cases}, indent=1) + "\n")


if __name__ == "__main__":
    main()
