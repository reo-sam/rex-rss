-- The database as M1.1 (schema version 3) created it, for the migration test. Copied from Rex.sq at e733c36.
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
CREATE TABLE EntryContent (
    entryId INTEGER NOT NULL PRIMARY KEY,
    content TEXT NOT NULL
);
CREATE TABLE Position (
    entryId INTEGER NOT NULL,
    full INTEGER NOT NULL DEFAULT 0,
    scrollFraction REAL NOT NULL,
    updated INTEGER NOT NULL,
    PRIMARY KEY (entryId, full)
);
CREATE TABLE FullContent (
    entryId INTEGER NOT NULL PRIMARY KEY,
    content TEXT NOT NULL,
    fetchedAt INTEGER NOT NULL,
    showing INTEGER NOT NULL DEFAULT 1
);
CREATE TABLE FeedSetting (
    feedId INTEGER NOT NULL PRIMARY KEY,
    alwaysFull INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE Outbox (
    entryId INTEGER NOT NULL PRIMARY KEY,
    read INTEGER NOT NULL,
    queuedAt INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    lastError TEXT
);
CREATE TABLE StarOutbox (
    entryId INTEGER NOT NULL PRIMARY KEY,
    starred INTEGER NOT NULL,
    queuedAt INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    lastError TEXT
);
CREATE TABLE KeyValue (
    key TEXT NOT NULL PRIMARY KEY,
    value TEXT NOT NULL
);
