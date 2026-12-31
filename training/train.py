"""Train the drowsiness GRU from recordings exported by the app.

  python train.py recording1.csv recording2.csv ...

CSV columns: session,time_ms,blink_left,blink_right,jaw_open,pitch,label (1 = drowsy).
Writes drowsy_gru.txt; copy it to app/src/main/assets/ and rebuild.
The last session (or more) is held out, so use several people and sessions.
"""
import csv, sys
import torch
from torch import nn

STEPS, HIDDEN = 150, 16  # 30 seconds at 5 readings per second

class Model(nn.Module):
    def __init__(self):
        super().__init__()
        self.gru = nn.GRU(4, HIDDEN, batch_first=True)
        self.out = nn.Linear(HIDDEN, 1)
    def forward(self, x):
        return self.out(self.gru(x)[1][0]).squeeze(1)

def export(model, path):
    g, o = model.gru, model.out
    rows = {"weight_i": g.weight_ih_l0, "weight_h": g.weight_hh_l0, "bias_i": g.bias_ih_l0,
            "bias_h": g.bias_hh_l0, "out_weight": o.weight, "out_bias": o.bias}
    with open(path, "w") as f:
        for name, value in rows.items():
            f.write(name + " " + " ".join(f"{v:.9g}" for v in value.detach().flatten().tolist()) + "\n")

def load(paths):
    sessions = {}
    for path in paths:
        with open(path) as f:
            for r in csv.reader(f):
                sessions.setdefault((path, r[0]), []).append((int(r[1]), [float(v) for v in r[2:6]], int(r[6])))
    out = []
    for rows in sessions.values():
        xs, ys, run, last, label = [], [], [], None, None
        for t, x, y in rows:
            if last is not None and (t - last > 1000 or y != label):
                run = []  # never mix gaps or both labels in one window
            run.append(x); last, label = t, y
            if len(run) >= STEPS and (len(run) - STEPS) % 25 == 0:
                xs.append(run[-STEPS:]); ys.append(y)
        if xs:
            out.append((torch.tensor(xs), torch.tensor(ys, dtype=torch.float32)))
    return out

def main(paths):
    data = load(paths)
    if len(data) < 2:
        sys.exit("Need at least 2 sessions of 30+ seconds each.")
    held = max(1, len(data) // 5)
    x = torch.cat([d[0] for d in data[:-held]]); y = torch.cat([d[1] for d in data[:-held]])
    vx = torch.cat([d[0] for d in data[-held:]]); vy = torch.cat([d[1] for d in data[-held:]])
    if y.min() == y.max():
        sys.exit("Training sessions need both alert and drowsy labels.")
    model = Model()
    opt = torch.optim.Adam(model.parameters(), lr=0.01)
    loss_fn = nn.BCEWithLogitsLoss(pos_weight=(y == 0).sum() / (y == 1).sum())
    for _ in range(30):
        for i in torch.randperm(len(x)).split(32):
            opt.zero_grad(); loss_fn(model(x[i]), y[i]).backward(); opt.step()
    with torch.no_grad():
        p = model(vx) > 0
    for name, cls in (("drowsy caught", 1), ("alert correct", 0)):
        m = vy == cls
        print(name, f"{(p[m] == bool(cls)).float().mean():.0%}" if m.any() else "no held-out examples")
    export(model, "drowsy_gru.txt")

if __name__ == "__main__":
    main(sys.argv[1:])
