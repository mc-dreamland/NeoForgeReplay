package studio.replaydesk;

import com.replaymod.pathing.player.RealtimeTimelinePlayer;

public interface DeskAccess {
    EditingDesk replaydesk$getDesk();
    RealtimeTimelinePlayer replaydesk$getPlayer();
}
