-- The database as Rex 0.3 (schema version 5, after 4.sqm) created it, for the migration test. Copied from Rex.sq at be33102.

CREATE TABLE Category (
    id INTEGER NOT NULL PRIMARY KEY,
    title TEXT NOT NULL
);

CREATE TABLE Feed (
    id INTEGER NOT NULL PRIMARY KEY,          -- Miniflux feed id
    title TEXT NOT NULL,
    siteUrl TEXT NOT NULL,
    feedUrl TEXT NOT NULL,
    categoryId INTEGER,
    lastPublished INTEGER,                    -- newest post, serverGone posts included
    removed INTEGER NOT NULL DEFAULT 0        -- no longer on the server (unsubscribed)
);

CREATE TABLE Entry (
    id INTEGER NOT NULL PRIMARY KEY,          -- Miniflux entry id
    feedId INTEGER NOT NULL,
    title TEXT NOT NULL,
    url TEXT NOT NULL,
    author TEXT NOT NULL DEFAULT '',
    published INTEGER NOT NULL,
    changedAt INTEGER NOT NULL,
    wordCount INTEGER NOT NULL DEFAULT 0,
    read INTEGER NOT NULL DEFAULT 0,
    starred INTEGER NOT NULL DEFAULT 0,
    serverGone INTEGER NOT NULL DEFAULT 0     -- Miniflux deleted it; kept here on purpose
);

CREATE INDEX Entry_feed_published ON Entry(feedId, published DESC, id DESC);

-- Post bodies live apart so lists never read them
CREATE TABLE EntryContent (
    entryId INTEGER NOT NULL PRIMARY KEY,
    content TEXT NOT NULL
);

-- Where the reader left each post. A post's feed version and its full article have positions of their own.
CREATE TABLE Position (
    entryId INTEGER NOT NULL,
    full INTEGER NOT NULL DEFAULT 0,
    scrollFraction REAL NOT NULL,
    updated INTEGER NOT NULL,
    PRIMARY KEY (entryId, full)
);

-- The full article, fetched through Miniflux when the feed sends only a summary. Kept here only:
-- Miniflux's own copy of the post is left as the feed sent it. `showing` is which version the post
-- was last read in.
CREATE TABLE FullContent (
    entryId INTEGER NOT NULL PRIMARY KEY,
    content TEXT NOT NULL,
    fetchedAt INTEGER NOT NULL,
    showing INTEGER NOT NULL DEFAULT 1
);

-- Per-blog choices made in Rex (kept apart from Feed, which every sync rewrites)
CREATE TABLE FeedSetting (
    feedId INTEGER NOT NULL PRIMARY KEY,
    alwaysFull INTEGER NOT NULL DEFAULT 0
);

-- Read status changes made in Rex, waiting to be sent to Miniflux. One row per post: the latest wish wins.
CREATE TABLE Outbox (
    entryId INTEGER NOT NULL PRIMARY KEY,
    read INTEGER NOT NULL,
    queuedAt INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    lastError TEXT
);

-- Stars set in Rex, waiting to be sent. One row per post holding the wanted state: Miniflux's star
-- endpoint toggles, so the server's current state is read before sending, and a retry or a double tap
-- can't flip a star the wrong way.
CREATE TABLE StarOutbox (
    entryId INTEGER NOT NULL PRIMARY KEY,
    starred INTEGER NOT NULL,
    queuedAt INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    lastError TEXT
);

-- The blog's subscription level, set in Rex and never sent to Miniflux (kept apart from Feed, which
-- every sync rewrites). 0 Front, 1 Shelf, 2 Digest, 3 Quiet. No row means Shelf. `byHand` is set when the
-- owner chose the level; such a blog is never suggested a move. `frontOrder` is the dragged order of Front.
CREATE TABLE FeedLevel (
    feedId INTEGER NOT NULL PRIMARY KEY,
    level INTEGER NOT NULL DEFAULT 1,
    byHand INTEGER NOT NULL DEFAULT 0,
    frontOrder INTEGER NOT NULL DEFAULT 0,
    changedAt INTEGER NOT NULL
);

-- Every level change, by hand or from an accepted suggestion
CREATE TABLE LevelChange (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER NOT NULL,
    fromLevel INTEGER NOT NULL,
    toLevel INTEGER NOT NULL,
    at INTEGER NOT NULL,
    automatic INTEGER NOT NULL
);

-- Each time Rex opened a post. Miniflux's read status is no guide to what was read: "mark all as read"
-- sets it too. `furthest` is the furthest scroll fraction reached; `timeSpent` is in milliseconds.
CREATE TABLE ReadEvent (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    entryId INTEGER NOT NULL,
    feedId INTEGER NOT NULL,
    opened INTEGER NOT NULL,
    furthest REAL NOT NULL DEFAULT 0,
    timeSpent INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX ReadEvent_feed_entry ON ReadEvent(feedId, entryId);

-- Level suggestions shown on the Levels screen. state: 0 waiting, 1 accepted, 2 dismissed, 3 undone.
CREATE TABLE LevelSuggestion (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER NOT NULL,
    fromLevel INTEGER NOT NULL,
    toLevel INTEGER NOT NULL,
    createdAt INTEGER NOT NULL,
    state INTEGER NOT NULL DEFAULT 0,
    decidedAt INTEGER
);

CREATE INDEX LevelSuggestion_feed ON LevelSuggestion(feedId, createdAt);

-- Phone-only mode (M4): each blog Rex fetches itself. `id` is also the blog's Feed id. The fetch
-- bookkeeping: validators from the last answer, and the backoff after failures (1 h, 6 h, 24 h).
CREATE TABLE LocalFeed (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedUrl TEXT NOT NULL UNIQUE,
    title TEXT NOT NULL,
    siteUrl TEXT NOT NULL DEFAULT '',
    addedAt INTEGER NOT NULL,
    etag TEXT,
    lastModified TEXT,
    lastFetched INTEGER,
    lastSuccess INTEGER,
    failures INTEGER NOT NULL DEFAULT 0,
    failingSince INTEGER,
    lastError TEXT,
    nextFetch INTEGER NOT NULL DEFAULT 0,
    removedAt INTEGER                         -- unsubscribed; deleted once Undo is no longer offered
);

-- Phone-only mode: every post ever seen in a blog's feed, by the key that recognises it (GUID, link or a
-- hash of title and date), with its stable local id (also its Entry id) and a hash of what it said, so a
-- changed post is updated in place. A row stays when its post is pruned, so the post isn't added again.
CREATE TABLE LocalEntry (
    entryId INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER NOT NULL,
    key TEXT NOT NULL,
    hash TEXT NOT NULL,
    firstSeen INTEGER NOT NULL,
    pruned INTEGER NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX LocalEntry_feed_key ON LocalEntry(feedId, key);

CREATE TABLE KeyValue (
    key TEXT NOT NULL PRIMARY KEY,
    value TEXT NOT NULL
);
