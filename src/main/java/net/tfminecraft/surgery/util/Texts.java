package net.tfminecraft.surgery.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Surgery's wording from {@code messages.yml}. Until {@link #load} it uses the copy bundled in the jar.
 *
 * <p>Placeholders are passed as name and value in turn. {@link Component} values keep their styling; everything else
 * is inserted as plain text.
 */
public final class Texts {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final PluginMessages BUNDLED = PluginMessages.bundled(Texts.class);
    private static volatile PluginMessages messages = BUNDLED;

    private Texts() {}

    public static void load(Plugin plugin) {
        messages = PluginMessages.load(plugin);
    }

    /** Reads the server's file again on the same instance, keeping the previous wording if it is broken. */
    public static void reload() {
        messages.reload();
    }

    /** Whether the server's message file had problems during load or reload. */
    public static boolean hasProblems() {
        return !messages.problems().isEmpty();
    }

    /** Problems reported during the last load or reload. */
    public static List<String> problems() {
        return messages.problems();
    }

    public static Message get(MessageType type, String key, Object... values) {
        return messages.get(key, type, args(values));
    }

    public static void send(CommandSender to, MessageType type, String key, Object... values) {
        get(type, key, values).send(to);
    }

    /** Sends an already-built component through the shared message system (preserves clicks and styling). */
    public static void sendComponent(CommandSender to, MessageType type, Component component) {
        messages.text("{body}", type, Arg.component("body", component)).send(to);
    }

    /** Menu title rendered in the dark palette for light inventory backgrounds. */
    public static Component title(String key, Object... values) {
        return get(MessageType.INFO, key, values).onLightBackground().component();
    }

    /** Non-italic display name for a menu item. */
    public static Component item(String key, Object... values) {
        return get(MessageType.INFO, key, values).item();
    }

    /** Visible plain text of a key, for labels inside another message. */
    public static String plain(String key, Object... values) {
        return get(MessageType.INFO, key, values).plain();
    }

    /** Visible plain text from the jar copy, ignoring blank or custom server overrides. */
    public static String bundledPlain(String key, Object... values) {
        return BUNDLED.get(key, MessageType.INFO, args(values)).plain();
    }

    /** Non-blank lines from a list (or multi-line) entry, rendered for menu item lore. */
    public static List<Component> itemLines(String key) {
        Message message = get(MessageType.INFO, key);
        if (message.isEmpty()) {
            return List.of();
        }
        List<Component> lines = new ArrayList<>();
        for (Component line : message.itemLines()) {
            if (!PLAIN.serialize(line).isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static Arg[] args(Object... values) {
        Arg[] args = new Arg[values.length / 2];
        for (int i = 0; i < args.length; i++) {
            String name = (String) values[2 * i];
            Object value = values[2 * i + 1];
            args[i] = value instanceof Component part ? Arg.component(name, part) : Arg.text(name, value);
        }
        return args;
    }
}
