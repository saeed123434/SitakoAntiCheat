package com.sitakoac.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public final class TextUtil {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private TextUtil() {}

    public static Component mm(String input) {
        if (input == null || input.isEmpty()) return Component.empty();
        return MM.deserialize(input);
    }

    public static String plain(Component comp) {
        return comp == null ? "" : PLAIN.serialize(comp);
    }

    public static String escape(String s) {
        if (s == null) return "";
        return s.replace("<", "\\<").replace(">", "\\>");
    }
}
