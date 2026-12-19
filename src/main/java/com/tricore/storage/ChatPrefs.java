package com.tricore.storage;

/**
 * A player's chat presentation preferences: a tag id (key into the configured {@code chat.tags})
 * and a name-color id (a {@code chat.colors} entry). Either may be null meaning "none / default".
 */
public record ChatPrefs(String tag, String color) {
    public static final ChatPrefs EMPTY = new ChatPrefs(null, null);
}
