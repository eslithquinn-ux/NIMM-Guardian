package de.nimmerland.guardian.core;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure helpers for the tool tracker: wildcard matching, readable action text, coordinates from payload text. */
public final class ToolActions {
    private ToolActions() {}

    private static final Pattern XYZ = Pattern.compile("\\bx=(-?[0-9.Ee-]+), y=(-?[0-9.Ee-]+), z=(-?[0-9.Ee-]+)");
    private static final Pattern FIELD = Pattern.compile("\\b%s=([^,\\]]*)");

    /** Matches ids against patterns with * wildcards, case-insensitive. */
    public static boolean matches(List<? extends String> patterns, String id) {
        for (String p : patterns) if (wildcard(p.toLowerCase(Locale.ROOT), id.toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    static boolean wildcard(String p, String s) {
        if (!p.contains("*")) return p.equals(s);
        String[] parts = p.split("\\*", -1);
        int at = 0;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (i == 0) { if (!s.startsWith(part)) return false; at = part.length(); continue; }
            if (i == parts.length - 1) return s.length() - part.length() >= at && s.endsWith(part);
            int idx = s.indexOf(part, at);
            if (idx < 0) return false;
            at = idx + part.length();
        }
        return true;
    }

    /** First x/y/z triple in a record's toString (BlockPos or plain fields), rounded down; null if none. */
    public static int[] coords(String details) {
        if (details == null) return null;
        Matcher m = XYZ.matcher(details);
        if (!m.find()) return null;
        try {
            return new int[]{(int) Math.floor(Double.parseDouble(m.group(1))), (int) Math.floor(Double.parseDouble(m.group(2))), (int) Math.floor(Double.parseDouble(m.group(3)))};
        } catch (NumberFormatException e) { return null; }
    }

    public static String field(String details, String name) {
        if (details == null) return null;
        Matcher m = Pattern.compile(String.format(FIELD.pattern(), Pattern.quote(name))).matcher(details);
        return m.find() ? m.group(1).trim() : null;
    }

    /** Human text for a toolgun network action; falls back to the action id with spaces. */
    public static String describe(String action, String details) {
        return switch (action) {
            case "save_sublevel" -> "saved a blueprint" + suffix(" \"", field(details, "fileName"), "\"");
            case "load_sublevel" -> "started placing a blueprint";
            case "complete_load_sublevel" -> "placed a blueprint";
            case "delete_sublevel" -> "DELETED a structure" + ("true".equals(field(details, "rangeDeleteEnabled")) ? " (range delete, " + field(details, "deleteRange") + " blocks)" : "");
            case "weld_sublevels", "finish_simple_weld" -> "welded structures together";
            case "disconnect_sublevel" -> "disconnected a structure";
            case "begin_translate_sublevel" -> "started moving a structure";
            case "finish_translate_sublevel" -> "false".equals(field(details, "confirm")) ? "cancelled a move" : "moved a structure";
            case "begin_rotate_sublevel" -> "started rotating a structure";
            case "finish_rotate_sublevel" -> "false".equals(field(details, "confirm")) ? "cancelled a rotation" : "rotated a structure";
            case "toggle_sublevel_collision" -> "toggled collision of a structure";
            case "query_vehicle_action" -> vehicleAction(field(details, "action"), field(details, "name"));
            case "request_query_vehicles" -> "opened the vehicle list";
            case "magnetic_gun_start" -> "grabbed a vehicle with a magnetic gun";
            case "magnetic_gun_stop" -> "released a vehicle from a magnetic gun";
            case "magnetic_gun_launch" -> "LAUNCHED a vehicle with a magnetic gun";
            case "magnetic_gun_freeze" -> "froze a vehicle with a magnetic gun";
            case "open_portable_structure_printer" -> "opened a portable printer";
            case "select_portable_structure_printer_blueprint" -> "selected a blueprint in a portable printer";
            case "print_portable_structure_printer" -> "printed a blueprint with a portable printer";
            case "use_portable_structure_printer_checklist_slot" -> "added materials to a portable printer";
            default -> action.replace('_', ' ');
        };
    }

    private static String vehicleAction(String a, String name) {
        if (a == null) return "used the vehicle list";
        return switch (a) {
            case "teleport" -> "teleported a vehicle";
            case "teleport_player_to_vehicle" -> "teleported themselves to a vehicle";
            case "rename" -> "renamed a vehicle" + suffix(" to \"", name, "\"");
            case "delete" -> "DELETED a vehicle from the vehicle list";
            case "recover" -> "recovered a vehicle";
            case "create_ghost" -> "created a ghost copy of a vehicle";
            default -> "vehicle list: " + a;
        };
    }

    private static String suffix(String pre, String v, String post) { return v == null || v.isBlank() ? "" : pre + v + post; }
}
