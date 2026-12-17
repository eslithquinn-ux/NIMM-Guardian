package de.nimmerland.guardian.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ToolActionsTest {
    @Test
    void parsesPayloadText() {
        String del = "DeleteSubLevelPayload[clickedPos=BlockPos{x=10, y=64, z=-5}, rangeDeleteEnabled=true, deleteRange=8]";
        assertArrayEquals(new int[]{10, 64, -5}, ToolActions.coords(del));
        assertEquals("DELETED a structure (range delete, 8 blocks)", ToolActions.describe("delete_sublevel", del));
        String q = "QueryVehicleActionPayload[subLevelId=1-2, action=rename, x=1.5, y=70.2, z=-3.7, name=Sky Barge]";
        assertEquals("renamed a vehicle to \"Sky Barge\"", ToolActions.describe("query_vehicle_action", q));
        assertArrayEquals(new int[]{1, 70, -4}, ToolActions.coords(q));
        String save = "SaveSubLevelPayload[clickedPos=BlockPos{x=1, y=2, z=3}, fileName=ship1, connectedSublevelProximity=2.0]";
        assertEquals("saved a blueprint \"ship1\"", ToolActions.describe("save_sublevel", save));
        assertNull(ToolActions.coords("MagneticGunLaunchPayload[subLevelId=x, hitX=1.0, hitY=2.0, hitZ=3.0]"));
        assertEquals("cancelled a move", ToolActions.describe("finish_translate_sublevel", "FinishTranslateSubLevelPayload[confirm=false]"));
    }

    @Test
    void wildcards() {
        List<String> p = List.of("adjust_*", "sync_*", "move_sublevel_point", "*_preview");
        assertTrue(ToolActions.matches(p, "adjust_rotate_sublevel"));
        assertTrue(ToolActions.matches(p, "request_query_vehicle_preview"));
        assertTrue(ToolActions.matches(p, "move_sublevel_point"));
        assertFalse(ToolActions.matches(p, "delete_sublevel"));
    }
}
