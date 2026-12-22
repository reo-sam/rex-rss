# Test server and fixtures

Development and CI use a disposable Miniflux filled with the owner's real subscriptions, never the owner's real server.

The source data lives in the private repository `rex-rss-testdata`: `rex-fixtures.json.gz` (41 feeds, 443 posts, exported read-only on 15 Dec 2026) and `fixtures/` (29 test posts, each with what it tests). It holds other people's posts and the owner's reading history, so it never enters this public repository; `.gitignore` excludes `testdata/`, `feeds/`, `fixtures/` and the export. CI checks it out into `testdata/` with the deploy key in the secret `REX_TESTDATA_SSH_KEY`.

| Path | What it is |
| --- | --- |
| `tools/make_feeds.py` | Turns the export into one Atom feed per blog (`feeds/<slug>.xml`), an OPML list and `feeds/manifest.json` |
| `tools/make_fixtures.py` | Regenerates the 29 test posts and their README from the export |
| `tools/seed.py` | Subscribes the test Miniflux to every generated feed in its original category and replays read and starred status. Safe to run twice; exits non-zero if anything is missing |
| `tools/check_server.py` | Read-only check after seeding: feed and post counts, read and starred status of every post against the export, and that each test post in `fixtures/` is on the server with the same body |
| `server/docker-compose.yml` | Postgres, Miniflux and an nginx feed server on one private network |

## Run it

```sh
git clone git@github.com:reo-sam/rex-rss-testdata.git testdata   # needs access
python3 tools/make_feeds.py testdata/rex-fixtures.json.gz feeds
cd server && docker compose up -d && cd ..
python3 tools/seed.py --manifest feeds/manifest.json
python3 tools/check_server.py --manifest feeds/manifest.json --fixtures testdata/fixtures \
    --expect-feeds 41 --expect-entries 443 --expect-read 215 --expect-starred 37
```

Then Rex's own sync code against it (creates a throwaway API key, checks the counts, sends one read and one unread change through the outbox, and puts the server back):

```sh
REX_TEST_SERVER=http://localhost:8080 REX_TEST_USER=admin REX_TEST_PASSWORD=test123 \
    ./gradlew :shared:jvmTest --tests io.github.reosam.rex.sync.SyncIntegrationTest
```

`AddBlogIntegrationTest` (M8) subscribes through the server as Add a blog does. It puts a made-up blog in the folder the feed server serves, so it also needs that folder, and removes the blog and its files again:

```sh
REX_TEST_SERVER=http://localhost:8080 REX_TEST_USER=admin REX_TEST_PASSWORD=test123 REX_TEST_FEEDS="$PWD/feeds" \
    ./gradlew :shared:jvmTest --tests io.github.reosam.rex.sync.AddBlogIntegrationTest
```

The test Miniflux is then at http://localhost:8080 (user `admin`, password `test123`) with 41 feeds and 443 posts, 215 read and 37 starred. Python 3.8+ only; no packages needed.

## Test status

- Generated feeds: all 41 parse cleanly with a standard feed parser; 443 posts.
- `seed.py`: run against real Miniflux 2.3.6 in Docker (M0): 41/41 feeds, 443/443 posts, 215 read, 37 starred; a second run changes nothing. Miniflux caps one page of entries at 1,000, so the script pages through them.
- `check_server.py`: all 29 test posts load. Miniflux trims whitespace at the end of a post body, so the check ignores whitespace at the ends.
- CI (`.github/workflows/ci.yml`) runs all of this on every push, after building the apps, and then `SyncIntegrationTest` (M1).
- The test server is pinned to `miniflux/miniflux:2.3.6` (M1), so a new release can't break CI unannounced.
- `docker-compose.yml` sets `FETCHER_ALLOW_PRIVATE_NETWORKS=1`, because Miniflux refuses feeds on private addresses by default, and turns off automatic clean-up so old fixture posts are kept.

## APK signing

Every APK built by CI is signed with one fixed key, so a newer APK installs as an update over an older one, and its version code is the CI run number, so it always counts as newer. The key and its password live in `rex-rss-testdata/signing/` (see the README there); CI checks out only that folder for the build job, and a step confirms the APK's certificate matches. Pull requests from other people's copies of the repository don't get the key and are signed with a throwaway one. Never replace the key: every installed copy would have to be uninstalled once.
