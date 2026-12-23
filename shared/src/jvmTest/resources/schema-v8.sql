-- The database as M7 Part 3 to M8 Part 2 (schema version 8) created it, for the migration test

CREATE TABLE Category (
    id INTEGER NOT NULL PRIMARY KEY,
    title TEXT NOT NULL
);

CREATE TABLE Feed (
    id INTEGER NOT NULL PRIMARY KEY,
    title TEXT NOT NULL,
    siteUrl TEXT NOT NULL,
    feedUrl TEXT NOT NULL,
    categoryId INTEGER,
    lastPublished INTEGER,
    removed INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE Entry (
    id INTEGER NOT NULL PRIMARY KEY,
    feedId INTEGER NOT NULL,
    title TEXT NOT NULL,
    url TEXT NOT NULL,
    author TEXT NOT NULL DEFAULT '',
    published INTEGER NOT NULL,
    changedAt INTEGER NOT NULL,
    wordCount INTEGER NOT NULL DEFAULT 0,
    read INTEGER NOT NULL DEFAULT 0,
    starred INTEGER NOT NULL DEFAULT 0,
    serverGone INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX Entry_feed_published ON Entry(feedId, published DESC, id DESC);

CREATE INDEX Entry_published ON Entry(published DESC, id DESC);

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
    showing INTEGER NOT NULL DEFAULT 1,
    wordCount INTEGER NOT NULL DEFAULT 0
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

CREATE TABLE FeedLevel (
    feedId INTEGER NOT NULL PRIMARY KEY,
    level INTEGER NOT NULL DEFAULT 1,
    byHand INTEGER NOT NULL DEFAULT 0,
    frontOrder INTEGER NOT NULL DEFAULT 0,
    changedAt INTEGER NOT NULL
);

CREATE TABLE LevelChange (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER NOT NULL,
    fromLevel INTEGER NOT NULL,
    toLevel INTEGER NOT NULL,
    at INTEGER NOT NULL,
    automatic INTEGER NOT NULL
);

CREATE TABLE ReadEvent (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    entryId INTEGER NOT NULL,
    feedId INTEGER NOT NULL,
    opened INTEGER NOT NULL,
    furthest REAL NOT NULL DEFAULT 0,
    timeSpent INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX ReadEvent_feed_entry ON ReadEvent(feedId, entryId);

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
    removedAt INTEGER
);

CREATE TABLE LocalEntry (
    entryId INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER NOT NULL,
    key TEXT NOT NULL,
    hash TEXT NOT NULL,
    firstSeen INTEGER NOT NULL,
    pruned INTEGER NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX LocalEntry_feed_key ON LocalEntry(feedId, key);

CREATE TABLE EntryTag (
    entryId INTEGER NOT NULL,
    tag TEXT NOT NULL,
    PRIMARY KEY (entryId, tag)
);

CREATE TABLE Rule (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER,
    kind INTEGER NOT NULL,
    value TEXT NOT NULL,
    createdAt INTEGER NOT NULL,
    fromSuggestion INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE EntryHidden (
    entryId INTEGER NOT NULL,
    ruleId INTEGER NOT NULL,
    PRIMARY KEY (entryId, ruleId)
);

CREATE INDEX EntryHidden_rule ON EntryHidden(ruleId);

CREATE TABLE Dislike (
    entryId INTEGER NOT NULL PRIMARY KEY,
    at INTEGER NOT NULL
);

CREATE TABLE RuleSuggestion (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    feedId INTEGER NOT NULL,
    kind INTEGER NOT NULL,
    value TEXT NOT NULL,
    createdAt INTEGER NOT NULL,
    state INTEGER NOT NULL DEFAULT 0,
    decidedAt INTEGER
);

CREATE INDEX RuleSuggestion_feed ON RuleSuggestion(feedId, state);

CREATE VIRTUAL TABLE EntrySearch USING fts4(title, body, tokenize=unicode61 "remove_diacritics=1");

CREATE TABLE ListenPosition (
    entryId INTEGER NOT NULL PRIMARY KEY,
    sentence INTEGER NOT NULL,
    full INTEGER NOT NULL DEFAULT 0,
    at INTEGER NOT NULL
);

CREATE TABLE ListenQueue (
    entryId INTEGER NOT NULL PRIMARY KEY,
    position INTEGER NOT NULL
);

CREATE TABLE KeyValue (
    key TEXT NOT NULL PRIMARY KEY,
    value TEXT NOT NULL
);
