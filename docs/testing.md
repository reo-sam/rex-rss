# Test server and fixtures

Development and CI use a disposable Miniflux filled with the owner's real subscriptions, never the owner's real server.

The source data lives in the private repository `rex-rss-testdata`: `rex-fixtures.json.gz` (41 feeds, 443 posts, exported read-only on 15 Dec 2026) and `fixtures/` (29 test posts, each with what it tests). It holds other people's posts and the owner's reading history, so it never enters this public repository; `.gitignore` excludes `testdata/`, `feeds/`, `fixtures/` and the export. CI checks it out into `testdata/` with the deploy key in the secret `REX_TESTDATA_SSH_KEY`.

| Path | What it is |
| --- | --- |
| `tools/make_feeds.py` | Turns the export into one Atom feed per blog (`feeds/<slug>.xml`), an OPML list and `feeds/manifest.json` |
| `tools/make_fixtures.py` | Regenerates the 29 test posts and their README from the export |
| `tools/seed.py` | Subscribes the test Miniflux to every generated feed in its original category and replays read and starred status. Safe to run twice; exits non-zero if anything is missing |
| `server/docker-compose.yml` | Postgres, Miniflux and an nginx feed server on one private network |

## Run it

```sh
git clone git@github.com:reo-sam/rex-rss-testdata.git testdata   # needs access
python3 tools/make_feeds.py testdata/rex-fixtures.json.gz feeds
cd server && docker compose up -d && cd ..
python3 tools/seed.py --manifest feeds/manifest.json
```

The test Miniflux is then at http://localhost:8080 (user `admin`, password `test123`) with 41 feeds and 443 posts, 215 read and 37 starred. Python 3.8+ only; no packages needed.

## Test status

- Generated feeds: all 41 parse cleanly with a standard feed parser; 443 posts.
- `seed.py`: tested end to end against a stand-in server implementing the same Miniflux API calls, including a second run. Not yet run against real Miniflux in Docker; that is part of task M0.
- `docker-compose.yml` sets `FETCHER_ALLOW_PRIVATE_NETWORKS=1`, because Miniflux refuses feeds on private addresses by default, and turns off automatic clean-up so old fixture posts are kept.
