package com.sitakobuildcreative.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

/**
 * Adventure MiniMessage helper for Paper 1.20.1.
 */
public final class TextUtil {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private TextUtil() {
    }

    public static Component mm(String input) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }
        return MM.deserialize(input);
    }

    public static String escape(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("<", "\\<");
    }
}
