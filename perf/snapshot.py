"""Saves API responses, to prove that an optimisation does not change them.

python perf/snapshot.py baseline
python perf/snapshot.py after
diff -r perf/results/snapshots/baseline perf/results/snapshots/after

The first run chooses 50 orders and saves their ids; later runs read the same orders.
"""

import json
import sys
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen

BASE_URL = "http://localhost:8080"
TOKEN_URL = "http://localhost:8180/realms/olist/protocol/openid-connect/token"
PERF = Path(__file__).parent
SNAPSHOTS = PERF / "results" / "snapshots"
IDS = SNAPSHOTS / "detail-ids.txt"


def fetch_token(username):
    form = urlencode({"grant_type": "password", "client_id": "olist-dev-cli", "username": username,
                      "password": f"{username}-dev-only"})
    with urlopen(TOKEN_URL, form.encode()) as response:
        return json.load(response)["access_token"]


def get(token, path):
    with urlopen(Request(BASE_URL + path, headers={"Authorization": f"Bearer {token}"})) as response:
        return response.read()


def choose_ids(token):
    """The unusual orders matter most: 20 with the most lines, 5 without lines, and 25 spread over all years."""
    total_pages = json.loads(get(token, "/api/orders?size=100"))["page"]["totalPages"]
    orders = []
    for i in range(20):
        orders += json.loads(get(token, f"/api/orders?size=100&page={i * total_pages // 20}"))["content"]
    by_lines = sorted(orders, key=lambda order: (-order["lineCount"], order["id"]))
    most_lines = by_lines[:20]
    no_lines = [order for order in by_lines if order["lineCount"] == 0][:5]
    chosen = [order["id"] for order in most_lines + no_lines]
    rest = [order["id"] for order in orders if order["id"] not in chosen]
    needed = 50 - len(chosen)
    return chosen + rest[::len(rest) // needed][:needed]


def main(label):
    tokens = {user: fetch_token(user) for user in ("admin1", "customer1", "seller1")}
    folder = SNAPSHOTS / label
    folder.mkdir(parents=True)
    if not IDS.exists():
        IDS.write_text("\n".join(choose_ids(tokens["admin1"])) + "\n", encoding="utf-8")
    for order_id in IDS.read_text(encoding="utf-8").split():
        (folder / f"detail-{order_id}.json").write_bytes(get(tokens["admin1"], f"/api/orders/{order_id}"))
    requests = json.loads((PERF / "lib" / "requests.json").read_text(encoding="utf-8"))
    for name, request in requests.items():
        (folder / f"{name}.json").write_bytes(get(tokens[request["user"]], request["path"]))
    print(f"{len(list(folder.iterdir()))} responses in {folder}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
