package com.replaymod.replay.production;

import com.replaymod.core.ReplayMod;
import com.replaymod.editor.gui.MarkerProcessor;
import com.replaymod.recording.ReplayModRecording;
import com.replaymod.recording.Setting;
import com.replaymod.recording.control.RecordingControlPayload;
import com.replaymod.recording.control.RecordingPacketFilter;
import com.replaymod.recording.instant.InstantRecording;
import com.replaymod.recording.mixin.NetworkManagerAccessor;
import com.replaymod.recording.packet.PacketListener;
import com.replaymod.recording.packet.RecordingResult;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.ReplaySessionHooks;
import io.netty.channel.Channel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import net.minecraft.text.Text;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.payload.MinecraftRegisterPayload;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;

/**
 * Owns the live recording state and the transitions between a live server and the replay viewer.
 * <p>
 * Recordings always start mid-session ({@link InstantRecording}) — by the player, or by the server through
 * {@link RecordingControlPayload} if the player enabled {@link Setting#AUTO_RECORD_MATCHES} — and end when stopped by
 * either, before the client switches to another world (see {@link RecordingPacketFilter}) or when it disconnects.
 * A recording the server started or stopped is saved under the file name the server sent with that message, if any;
 * every other recording is named after the time it started.
 */
public final class ProductionReplaySessionController implements ReplaySessionHooks.Handler {
    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/ProductionSession");
    private static final long TRANSITION_TIMEOUT_MS = 15_000L;
    private static final SystemToast.Type RECORDING_SAVE_TOAST = new SystemToast.Type();
    private static final SystemToast.Type RECORDING_STATE_TOAST = new SystemToast.Type();
    private static final ProductionReplaySessionController INSTANCE = new ProductionReplaySessionController();
    /** Sent to the server by HeyPixel's pause menu once its hold-to-confirm "return to lobby" button completes. */
    private static final String LOBBY_COMMAND = "hub";

    private ReplayMod core;
    private ReplaySessionState state = ReplaySessionState.LIVE_IDLE;
    private ReturnTarget returnTarget;
    private ControlledTransitionToken transitionToken;
    private boolean initialized;
    /** A stop was requested while the recording was still starting; it is stopped as soon as it is live. */
    private boolean stopWhenStarted;
    private final RecordingPacketFilter packetFilter = new RecordingPacketFilter(this::onWorldSwitch);

    public static ProductionReplaySessionController getInstance() {
        return INSTANCE;
    }

    public void initialize(ReplayMod core) {
        if (initialized) {
            return;
        }
        initialized = true;
        this.core = core;
        ReplaySessionHooks.install(this);
        NeoForge.EVENT_BUS.addListener(this::onLoggingIn);
        NeoForge.EVENT_BUS.addListener(this::onLoggingOut);
        LOGGER.info("Production replay session controller initialized");
    }

    public ReplaySessionState getState() {
        return state;
    }

    public boolean isLiveServer() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc != null
                && mc.getNetworkHandler() != null
                && mc.getCurrentServerEntry() != null
                && ReplayModReplay.instance.getReplayHandler() == null;
    }

    /** In a live world (server or singleplayer), where a recording can be started. */
    public boolean isInWorld() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc != null
                && mc.getNetworkHandler() != null
                && mc.world != null
                && ReplayModReplay.instance.getReplayHandler() == null;
    }

    public boolean canOpenReplayCenter() {
        return isLiveServer() && isStableLiveState(state);
    }

    public void startRecording() {
        startRecording(null);
    }

    /** @param serverReplayName file name requested by the server starting this recording, or {@code null} */
    private void startRecording(String serverReplayName) {
        if (state != ReplaySessionState.LIVE_IDLE || !isInWorld()) {
            return;
        }
        stopWhenStarted = false;
        setState(ReplaySessionState.STARTING_RECORDING, "starting recording");
        InstantRecording.StartResult result;
        try {
            result = InstantRecording.start(core,
                    ReplayModRecording.instance.getConnectionEventHandler(), packetFilter, listener -> {
                        if (state != ReplaySessionState.STARTING_RECORDING) {
                            return;
                        }
                        if (listener == null) {
                            setState(ReplaySessionState.LIVE_IDLE, "recording failed to start");
                            return;
                        }
                        setState(ReplaySessionState.LIVE_RECORDING, "recording started");
                        showStateToast("replaymod.production.recording_started",
                                "replaymod.production.recording_started.detail");
                        if (stopWhenStarted) {
                            stopRecording("stop requested while starting");
                        }
                    });
        } catch (RuntimeException e) {
            setState(ReplaySessionState.LIVE_IDLE, "recording failed to start");
            throw e;
        }
        LOGGER.info("Recording start requested: {}", result);
        if (result != InstantRecording.StartResult.STARTED) {
            setState(ReplaySessionState.LIVE_IDLE, "recording did not start: " + result);
        } else {
            nameReplay(currentPacketListener(), serverReplayName);
        }
        switch (result) {
            case CONFIGURATION_UNAVAILABLE -> warn("replaymod.production.instant_unavailable");
            case FAILED -> warn("replaymod.chat.recordingfailed");
            default -> {
            }
        }
    }

    /**
     * Saves the current recording. Returns right away: the recorder is detached immediately, so a new recording may
     * start while this one is still being saved in the background.
     */
    public void stopRecording(String reason) {
        stopRecording(reason, null);
    }

    /**
     * @param serverReplayName file name requested by the server stopping this recording, or {@code null}; takes
     *                         precedence over the one it was started with
     */
    private void stopRecording(String reason, String serverReplayName) {
        PacketListener listener = currentPacketListener();
        if (state == ReplaySessionState.STARTING_RECORDING) {
            LOGGER.info("Recording will stop once started: {}", reason);
            stopWhenStarted = true;
            nameReplay(listener, serverReplayName);
            return;
        }
        if (state != ReplaySessionState.LIVE_RECORDING && state != ReplaySessionState.LIVE_PAUSED) {
            return;
        }
        stopWhenStarted = false;
        setState(ReplaySessionState.LIVE_IDLE, "recording stopped: " + reason);
        if (listener == null) {
            return;
        }
        nameReplay(listener, serverReplayName);
        listener.finishRecording(false).whenComplete((result, throwable) -> core.runLater(() -> {
            if (throwable != null) {
                LOGGER.error("Failed to save recording", unwrap(throwable));
                showRecordingSaveFailureToast();
            } else {
                showRecordingSavedToast(result);
            }
        }));
        ReplayModRecording.instance.getConnectionEventHandler().reset();
    }

    private static void nameReplay(PacketListener listener, String serverReplayName) {
        if (listener != null && serverReplayName != null) {
            LOGGER.info("Recording will be saved as \"{}\" as requested by the server", serverReplayName);
            listener.setReplayName(serverReplayName);
        }
    }

    /**
     * Start/stop shortcut.
     */
    public void toggleRecording() {
        if (state == ReplaySessionState.LIVE_RECORDING || state == ReplaySessionState.LIVE_PAUSED) {
            stopRecording("toggled by player");
        } else {
            startRecording();
        }
    }

    /** Handles {@link RecordingControlPayload} from the server; called on the client thread. */
    public void onServerRecordingControl(RecordingControlPayload payload) {
        switch (payload.action()) {
            case RecordingControlPayload.ACTION_START -> {
                if (!core.getSettingsRegistry().get(Setting.AUTO_RECORD_MATCHES)) {
                    LOGGER.info("Ignoring server request to start recording because autoRecordMatches is disabled");
                    return;
                }
                startRecording(payload.replayName());
            }
            case RecordingControlPayload.ACTION_STOP -> stopRecording("stopped by server", payload.replayName());
            default -> LOGGER.warn("Ignoring unknown recording control action {}", payload.action());
        }
    }

    private void onWorldSwitch(PacketListener listener) {
        if (listener == currentPacketListener()) {
            stopRecording("world switch");
        }
    }

    public void requestRecordingActions(Screen returnScreen) {
        if (state != ReplaySessionState.LIVE_RECORDING && state != ReplaySessionState.LIVE_PAUSED) {
            return;
        }
        MinecraftClient.getInstance().setScreen(new RecordingActionsScreen(returnScreen));
    }

    public void requestPauseRecording() {
        if (state != ReplaySessionState.LIVE_RECORDING || !hasRecorder()) {
            return;
        }
        addMarker(MarkerProcessor.MARKER_NAME_START_CUT);
        setState(ReplaySessionState.LIVE_PAUSED, "recording paused");
        showStateToast("replaymod.production.recording_paused",
                "replaymod.production.recording_paused.detail");
    }

    public void requestResumeRecording() {
        if (state != ReplaySessionState.LIVE_PAUSED || !hasRecorder()) {
            return;
        }
        addMarker(MarkerProcessor.MARKER_NAME_END_CUT);
        setState(ReplaySessionState.LIVE_RECORDING, "recording resumed");
        showStateToast("replaymod.production.recording_resumed",
                "replaymod.production.recording_resumed.detail");
    }

    private void showRecordingSavedToast(RecordingResult result) {
        int outputCount = result == null ? 0 : result.getOutputPaths().size();
        if (outputCount <= 0) {
            return;
        }
        Text detail;
        if (outputCount == 1) {
            String fileName = result.getOutputPaths().get(0).getKey().getFileName().toString();
            detail = Text.translatable("replaymod.production.recording_saved.file", fileName);
        } else {
            detail = Text.translatable("replaymod.production.recording_saved.multiple", outputCount);
        }
        showToast(RECORDING_SAVE_TOAST, Text.translatable("replaymod.production.recording_saved"), detail);
    }

    private void showRecordingSaveFailureToast() {
        showToast(RECORDING_SAVE_TOAST, Text.translatable("replaymod.production.save_failed"),
                Text.translatable("replaymod.production.save_failed.detail"));
    }

    private void showStateToast(String title, String detail) {
        showToast(RECORDING_STATE_TOAST, Text.translatable(title), Text.translatable(detail));
    }

    /**
     * Toasts lay out their text on creation, which uploads glyphs and therefore must happen on the render thread.
     * State changes are also reported from the network and save threads.
     */
    private static void showToast(SystemToast.Type type, Text title, Text detail) {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> SystemToast.show(mc.getToastManager(), type, title, detail));
    }

    @Override
    public boolean prepareReplayLaunch(ReplaySessionHooks.ReplayLaunch launch) {
        if (!isLiveServer() || !isStableLiveState(state)) {
            return false;
        }
        if (returnTarget == null) {
            returnTarget = captureCurrentTarget();
        }
        if (returnTarget == null) {
            warn("replaymod.production.invalid_server");
            return true;
        }

        PacketListener listener = currentPacketListener();
        if (state == ReplaySessionState.LIVE_IDLE || listener == null) {
            beginReplayTransition(launch);
            return true;
        }
        setState(ReplaySessionState.FINALIZING_RECORDING, "finalizing recording before replay launch");
        listener.finishRecording(false).whenComplete((result, throwable) -> core.runLater(() -> {
            if (throwable != null) {
                LOGGER.error("Cannot enter replay because recording finalization failed", unwrap(throwable));
                returnTarget = null;
                setState(ReplaySessionState.LIVE_IDLE, "pre-replay finalization failed");
                showRecordingSaveFailureToast();
                return;
            }
            showRecordingSavedToast(result);
            beginReplayTransition(launch);
        }));
        return true;
    }

    private void beginReplayTransition(ReplaySessionHooks.ReplayLaunch launch) {
        MinecraftClient mc = MinecraftClient.getInstance();
        setState(ReplaySessionState.REPLAY_TRANSITION, "opening replay world");
        ControlledTransitionToken token = beginControlledTransition(TransitionDirection.TO_REPLAY);
        mc.setScreen(transitionScreen());
        try {
            // disconnectWithProgressScreen only unloads the world and leaves the socket open; close it like vanilla's
            // quit does, or the server keeps the player online and rejects the rejoin until the old session times out
            if (mc.world != null) {
                mc.world.disconnect(ClientWorld.QUITTING_MULTIPLAYER_TEXT);
            }
            mc.disconnectWithProgressScreen();
            launch.run();
            if (ReplayModReplay.instance.getReplayHandler() != null) {
                setState(ReplaySessionState.REPLAY, "replay world opened");
            } else if (isLiveServer()) {
                returnTarget = null;
                setState(ReplaySessionState.LIVE_IDLE, "replay launch cancelled before disconnect");
            } else {
                beginReturnToServer("replay launch ended without a replay world");
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Failed to open replay", e);
            if (isLiveServer()) {
                returnTarget = null;
                setState(ReplaySessionState.LIVE_IDLE, "replay launch failed before disconnect");
                warn("replaymod.production.replay_failed");
            } else {
                beginReturnToServer("replay launch failed");
            }
        } finally {
            clearControlledTransition(token);
        }
    }

    @Override
    public boolean requestExitReplay() {
        if (!isManagedReplaySession()) {
            return false;
        }
        if (state != ReplaySessionState.REPLAY || ReplayModReplay.instance.getReplayHandler() == null) {
            return true; // already on the way back
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        setState(ReplaySessionState.RETURNING, "explicit replay exit");
        ControlledTransitionToken token = beginControlledTransition(TransitionDirection.FROM_REPLAY);
        mc.setScreen(transitionScreen());
        try {
            ReplayModReplay.instance.getReplayHandler().endReplay();
        } catch (IOException e) {
            LOGGER.error("Failed to close replay cleanly", e);
            ReplayModReplay.instance.forcefullyStopReplay();
            if (mc.world != null) {
                mc.disconnectWithProgressScreen();
            }
            connectToReturnTarget();
        } finally {
            clearControlledTransition(token);
        }
        return true;
    }

    /**
     * HeyPixel replaces the pause menu with screens of its own, which have no button to exit a replay. Their
     * "return to lobby" button sends {@value #LOBBY_COMMAND} to the server; a replay has no server to act on it, so
     * there it exits the replay instead, like the close button of the replay overlay.
     *
     * @return whether the command was consumed and must not be sent
     */
    public boolean exitReplayOnLobbyCommand(String command) {
        return LOBBY_COMMAND.equals(command) && exitReplayLater("lobby command");
    }

    /**
     * The "disconnect" button of those pause menus quits the world like vanilla's, which would tear the replay down
     * without returning to the server; inside a replay it exits the replay as well.
     *
     * @return whether the quit was consumed and must not proceed
     */
    public boolean exitReplayOnQuit() {
        return exitReplayLater("disconnect button");
    }

    private boolean exitReplayLater(String reason) {
        ReplayHandler replayHandler = ReplayModReplay.instance.getReplayHandler();
        if (replayHandler == null) {
            return false;
        }
        LOGGER.info("Exiting replay on {}", reason);
        // Deferred because the pause menu may close itself right after, which would replace the screens of the
        // transition back to the server
        core.runLater(() -> {
            if (ReplayModReplay.instance.getReplayHandler() == replayHandler) {
                ReplaySessionHooks.exitReplay(replayHandler);
            }
        });
        return true;
    }

    @Override
    public boolean isManagedReplaySession() {
        return returnTarget != null && (state == ReplaySessionState.REPLAY_TRANSITION
                || state == ReplaySessionState.REPLAY || state == ReplaySessionState.RETURNING);
    }

    @Override
    public void onReplayClosed() {
        if (state == ReplaySessionState.RETURNING) {
            transitionToken = null;
            connectToReturnTarget();
        }
    }

    @Override
    public boolean completeReplaySession() {
        if (returnTarget == null || (state != ReplaySessionState.REPLAY
                && state != ReplaySessionState.REPLAY_TRANSITION)) {
            return false;
        }
        beginReturnToServer("managed replay task completed");
        return true;
    }

    private void beginReturnToServer(String reason) {
        MinecraftClient mc = MinecraftClient.getInstance();
        setState(ReplaySessionState.RETURNING, reason);
        ControlledTransitionToken token = beginControlledTransition(TransitionDirection.FROM_REPLAY);
        mc.setScreen(transitionScreen());
        if (ReplayModReplay.instance.getReplayHandler() != null) {
            try {
                ReplayModReplay.instance.getReplayHandler().endReplay();
                return;
            } catch (IOException e) {
                LOGGER.error("Failed to close replay before reconnect", e);
                ReplayModReplay.instance.forcefullyStopReplay();
                if (mc.world != null) {
                    mc.disconnectWithProgressScreen();
                }
            } finally {
                clearControlledTransition(token);
            }
        } else {
            clearControlledTransition(token);
        }
        connectToReturnTarget();
    }

    private void connectToReturnTarget() {
        ReturnTarget target = returnTarget;
        if (target == null) {
            setState(ReplaySessionState.LIVE_IDLE, "return target missing");
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        LOGGER.info("Reconnecting managed replay session to {}", target.address);
        net.minecraft.client.gui.screen.multiplayer.ConnectScreen.connect(
                reconnectScreen(target), mc, target.address, target.serverInfo, false, null);
    }

    public void tick() {
        if (transitionToken != null && System.currentTimeMillis() > transitionToken.deadline) {
            LOGGER.warn("Controlled replay transition {} expired", transitionToken.id);
            transitionToken = null;
        }
    }

    public boolean shouldSuppressLogoutEvent() {
        ControlledTransitionToken token = transitionToken;
        if (!isControlledTransitionActive(token)) {
            return false;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientConnection currentConnection = mc.getNetworkHandler() == null
                ? null : mc.getNetworkHandler().getConnection();
        return token.expectedConnection == currentConnection;
    }

    public Screen replaceTransitionScreen(Screen requested) {
        return isControlledTransitionActive(transitionToken) ? transitionScreen() : requested;
    }

    public Screen filterOpeningScreen(Screen requested) {
        if (isControlledTransitionActive(transitionToken) && (requested instanceof TitleScreen
                || requested instanceof MultiplayerScreen || requested instanceof DisconnectedScreen)) {
            return transitionScreen();
        }
        if (state == ReplaySessionState.RETURNING && requested instanceof DisconnectedScreen && returnTarget != null) {
            return reconnectScreen(returnTarget);
        }
        return requested;
    }

    private void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (ReplayModReplay.instance.getReplayHandler() != null) {
            return; // the replay viewer's own connection
        }
        announceRecordingControlChannel(event.getConnection());
        completeManagedReturnIfNeeded();
        // Normally already stopped by RecordingPacketFilter before the join packet was applied
        stopRecording("joined world");
        if (state == ReplaySessionState.STARTING_RECORDING) {
            // The recorder belongs to the previous world; InstantRecording aborts once it notices it was replaced
            PacketListener listener = currentPacketListener();
            if (listener != null) {
                listener.finishRecording(false);
            }
            ReplayModRecording.instance.getConnectionEventHandler().reset();
        }
        if (state != ReplaySessionState.LIVE_IDLE) {
            setState(ReplaySessionState.LIVE_IDLE, "joined world");
        }
    }

    /**
     * NeoForge only announces configuration-phase channels to non-NeoForge servers, but Bukkit-based servers only
     * deliver plugin messages on channels the client registered, so register the play-phase control channel here.
     */
    private static void announceRecordingControlChannel(ClientConnection connection) {
        connection.send(new CustomPayloadC2SPacket(
                new MinecraftRegisterPayload(Set.of(RecordingControlPayload.ID.id()))));
    }

    private void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        stopRecording("disconnected");
    }

    private void completeManagedReturnIfNeeded() {
        if (returnTarget != null) {
            transitionToken = null;
            returnTarget = null;
            LOGGER.info("Managed replay return completed with state {}", state);
        }
    }

    private PacketListener currentPacketListener() {
        return ReplayModRecording.instance.getConnectionEventHandler().getPacketListener();
    }

    private boolean hasRecorder() {
        return currentPacketListener() != null;
    }

    private void addMarker(String markerName) {
        PacketListener listener = currentPacketListener();
        if (listener != null) {
            listener.addMarker(markerName);
            LOGGER.info("Added recording control marker {} state={}", markerName, state);
        }
    }

    private ReturnTarget captureCurrentTarget() {
        MinecraftClient mc = MinecraftClient.getInstance();
        ServerInfo info = mc.getCurrentServerEntry();
        if (info == null || !ServerAddress.isValid(info.address)) {
            return null;
        }
        ServerInfo copy = new ServerInfo(info.name, info.address, info.getServerType());
        copy.copyFrom(info);
        return new ReturnTarget(ServerAddress.parse(info.address), copy);
    }

    private Screen reconnectScreen(ReturnTarget target) {
        return new ConfirmScreen(retry -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (retry) {
                setState(ReplaySessionState.RETURNING, "retrying server rejoin");
                net.minecraft.client.gui.screen.multiplayer.ConnectScreen.connect(
                        reconnectScreen(target), mc, target.address, target.serverInfo, false, null);
            } else {
                mc.stop();
            }
        }, Text.translatable("replaymod.production.reconnect_failed"),
                Text.translatable("replaymod.production.reconnect_failed.detail"),
                Text.translatable("replaymod.production.retry"),
                Text.translatable("replaymod.production.exit_game"));
    }

    private Screen transitionScreen() {
        return new MessageScreen(Text.translatable("replaymod.production.transition"));
    }

    private void warn(String translationKey) {
        if (core != null) {
            core.printWarningToChat(translationKey);
        }
    }

    private void setState(ReplaySessionState newState, String reason) {
        ReplaySessionState oldState = state;
        state = newState;
        LOGGER.info("Replay session state {} -> {} ({})", oldState, newState, reason);
    }

    private ControlledTransitionToken beginControlledTransition(TransitionDirection direction) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientConnection connection = mc.getNetworkHandler() == null
                ? null : mc.getNetworkHandler().getConnection();
        ControlledTransitionToken token = new ControlledTransitionToken(
                direction, connection, System.currentTimeMillis() + TRANSITION_TIMEOUT_MS);
        transitionToken = token;
        LOGGER.info("Created controlled transition {} direction={} connection={}",
                token.id, direction, connection == null ? "none" : connectionId(connection));
        return token;
    }

    private void clearControlledTransition(ControlledTransitionToken token) {
        if (transitionToken == token) {
            transitionToken = null;
            LOGGER.info("Cleared controlled transition {}", token.id);
        }
    }

    private boolean isControlledTransitionActive(ControlledTransitionToken token) {
        if (token == null || System.currentTimeMillis() > token.deadline) {
            return false;
        }
        return token.direction == TransitionDirection.TO_REPLAY
                ? state == ReplaySessionState.REPLAY_TRANSITION
                : state == ReplaySessionState.RETURNING;
    }

    private static boolean isStableLiveState(ReplaySessionState value) {
        return value == ReplaySessionState.LIVE_IDLE
                || value == ReplaySessionState.LIVE_RECORDING
                || value == ReplaySessionState.LIVE_PAUSED;
    }

    private static String connectionId(ClientConnection connection) {
        Channel channel = ((NetworkManagerAccessor) connection).getChannel();
        return channel == null ? "unbound" : channel.id().asShortText();
    }

    private static Throwable unwrap(Throwable throwable) {
        return throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause() : throwable;
    }

    private static final class ReturnTarget {
        private final ServerAddress address;
        private final ServerInfo serverInfo;

        private ReturnTarget(ServerAddress address, ServerInfo serverInfo) {
            this.address = address;
            this.serverInfo = serverInfo;
        }
    }

    private static final class ControlledTransitionToken {
        private final UUID id = UUID.randomUUID();
        private final TransitionDirection direction;
        private final ClientConnection expectedConnection;
        private final long deadline;

        private ControlledTransitionToken(TransitionDirection direction, ClientConnection expectedConnection,
                                          long deadline) {
            this.direction = direction;
            this.expectedConnection = expectedConnection;
            this.deadline = deadline;
        }
    }

    private enum TransitionDirection {
        TO_REPLAY,
        FROM_REPLAY
    }

    private final class RecordingActionsScreen extends Screen {
        private final Screen parent;

        private RecordingActionsScreen(Screen parent) {
            super(Text.translatable("replaymod.production.recording_actions.title"));
            this.parent = parent;
        }

        @Override
        protected void init() {
            int centerX = width / 2;
            boolean paused = state == ReplaySessionState.LIVE_PAUSED;
            addDrawableChild(ButtonWidget.builder(
                    Text.translatable(paused
                            ? "replaymod.production.resume_recording"
                            : "replaymod.production.pause_recording"), button -> {
                        MinecraftClient.getInstance().setScreen(parent);
                        if (paused) {
                            requestResumeRecording();
                        } else {
                            requestPauseRecording();
                        }
                    }).dimensions(centerX - 102, height / 2 - 10, 100, 20).build());
            addDrawableChild(ButtonWidget.builder(
                    Text.translatable("replaymod.production.finish_recording"), button -> {
                        MinecraftClient.getInstance().setScreen(parent);
                        stopRecording("finished by player");
                    }).dimensions(centerX + 2, height / 2 - 10, 100, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.translatable("gui.cancel"), button -> close())
                    .dimensions(centerX - 100, height / 2 + 18, 200, 20).build());
        }

        @Override
        public void close() {
            MinecraftClient.getInstance().setScreen(parent);
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            // The background is drawn by super.render, and text colors need an opaque alpha channel since 1.21.6
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, height / 2 - 42, 0xffffffff);
        }
    }
}
