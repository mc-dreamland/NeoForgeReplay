package com.replaymod.recording.packet;

import com.github.steveice10.netty.buffer.PooledByteBufAllocator;
import com.github.steveice10.packetlib.tcp.io.ByteBufNetOutput;
import com.google.gson.Gson;
import com.replaymod.core.ReplayMod;
import com.replaymod.core.utils.Restrictions;
import com.replaymod.core.utils.Utils;
import com.replaymod.core.versions.MCVer;
import com.replaymod.editor.gui.MarkerProcessor;
import com.replaymod.recording.ReplayModRecording;
import com.replaymod.recording.Setting;
import com.replaymod.recording.gui.GuiSavingReplay;
import com.replaymod.recording.handler.ConnectionEventHandler;
import com.replaymod.replaystudio.PacketData;
import com.replaymod.replaystudio.data.Marker;
import com.replaymod.replaystudio.io.ReplayOutputStream;
import com.replaymod.replaystudio.lib.viaversion.api.protocol.packet.State;
import com.replaymod.replaystudio.protocol.Packet;
import com.replaymod.replaystudio.replay.ReplayFile;
import com.replaymod.replaystudio.replay.ReplayMetaData;
import de.johni0702.minecraft.gui.container.VanillaGuiScreen;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.util.AttributeKey;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.s2c.login.LoginHelloS2CPacket;
import net.minecraft.network.packet.s2c.play.CustomPayloadS2CPacket;
import net.minecraft.network.packet.s2c.play.DisconnectS2CPacket;
import net.minecraft.entity.Entity;
import net.minecraft.network.NetworkState;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.LiteralText;
import net.minecraft.util.crash.CrashReport;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

//#if MC>=12006
//$$ import com.replaymod.recording.mixin.DecoderHandlerAccessor;
//$$ import net.minecraft.network.NetworkState;
//$$ import net.minecraft.network.handler.DecoderHandler;
//$$ import net.minecraft.network.handler.NetworkStateTransitions;
//$$ import net.minecraft.network.packet.s2c.config.ReadyS2CPacket;
//$$ import net.minecraft.network.state.LoginStates;
//#else
//#if MC>=12002
//$$ import net.minecraft.network.packet.s2c.login.LoginSuccessS2CPacket;
//#endif
//#endif

//#if MC>=12106
//$$ import net.minecraft.network.packet.s2c.play.WaypointS2CPacket;
//#endif

//#if MC>=12002
//$$ import net.minecraft.entity.EntityType;
//$$ import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
//#else
import net.minecraft.network.packet.s2c.play.PlayerSpawnS2CPacket;
//#endif

//#if MC>=10800
//#if MC<10904
//$$ import net.minecraft.network.play.server.S46PacketSetCompressionLevel;
//#endif
import net.minecraft.network.packet.s2c.login.LoginCompressionS2CPacket;
import net.minecraft.network.packet.s2c.play.ResourcePackSendS2CPacket;
import net.minecraft.network.NetworkSide;
//#endif

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.replaymod.core.versions.MCVer.*;
import static com.replaymod.replaystudio.util.Utils.writeInt;

//#if MC>=11904
//$$ import net.minecraft.network.PacketBundleHandler;
//$$ import java.util.ArrayList;
//#endif

@ChannelHandler.Sharable // so we can re-order it
public class PacketListener extends ChannelInboundHandlerAdapter {

    public static final String RAW_RECORDER_KEY = "replay_recorder_raw";
    public static final String DECODED_RECORDER_KEY = "replay_recorder_decoded";

    public static final String DECOMPRESS_KEY = "decompress";
    public static final String DECODER_KEY = "decoder";

    private static final MinecraftClient mc = getMinecraft();
    private static final Logger logger = LogManager.getLogger();

    private final ReplayMod core;
    private final Path outputPath;
    private final ReplayFile replayFile;

    private final ResourcePackRecorder resourcePackRecorder;

    private final ExecutorService saveService = Executors.newSingleThreadExecutor();
    private final ReplayOutputStream packetOutputStream;

    private ReplayMetaData metaData;

    private final Channel channel;
    private Packet currentRawPacket;

    private final long startTime;
    private long lastSentPacket;
    private long timePassedWhilePaused;
    private volatile boolean serverWasPaused;

    /**
     * Used to keep track of the last metadata save job submitted to the save service and
     * as such prevents unnecessary writes.
     */
    private final AtomicInteger lastSaveMetaDataId = new AtomicInteger();
    private final AtomicBoolean finishing = new AtomicBoolean();
    private final CompletableFuture<RecordingResult> finishFuture = new CompletableFuture<>();
    private final AtomicReference<Throwable> saveFailure = new AtomicReference<>();
    private volatile boolean acceptingPackets = true;

    /**
     * Optional version-specific inspection of decoded inbound packets, see {@link InboundPacketFilter}.
     * Set before the recorder is attached to the pipeline.
     */
    private InboundPacketFilter inboundPacketFilter;
    /** Set on the netty thread once {@link #inboundPacketFilter} stopped this recording; nothing after is saved. */
    private volatile boolean stoppedByFilter;
    /** Whether a recording ended by the connection closing shows the saving/rename GUI. */
    private boolean savingGuiOnDisconnect = true;
    /** Name the finished replay is published under instead of the name of the recording file, see the setter. */
    private volatile String publishName;

    public PacketListener(ReplayMod core, Channel channel, Path outputPath, ReplayFile replayFile, ReplayMetaData metaData) throws IOException {
        this.core = core;
        this.channel = channel;
        this.outputPath = outputPath;
        this.replayFile = replayFile;
        this.metaData = metaData;
        this.resourcePackRecorder = new ResourcePackRecorder(replayFile);
        this.packetOutputStream = replayFile.writePacketData();
        this.startTime = metaData.getDate();

        saveMetaData();
    }

    private void saveMetaData() {
        int id = lastSaveMetaDataId.incrementAndGet();
        saveService.submit(() -> {
            if (lastSaveMetaDataId.get() != id) {
                return; // Another job has been scheduled, it will do the hard work.
            }
            try {
                synchronized (replayFile) {
                    if (ReplayMod.isMinimalMode()) {
                        metaData.setFileFormat("MCPR");
                        metaData.setFileFormatVersion(ReplayMetaData.CURRENT_FILE_FORMAT_VERSION);
                        metaData.setProtocolVersion(MCVer.getProtocolVersion());
                        metaData.setGenerator("ReplayMod in Minimal Mode");

                        try (OutputStream out = replayFile.write("metaData.json")) {
                            String json = (new Gson()).toJson(metaData);
                            out.write(json.getBytes());
                        }
                    } else {
                        replayFile.writeMetaData(MCVer.getPacketTypeRegistry(State.LOGIN), metaData);
                    }
                }
            } catch (IOException e) {
                logger.error("Writing metadata:", e);
                saveFailure.compareAndSet(null, e);
            }
        });
    }

    public void save(net.minecraft.network.Packet packet) {
        Packet encoded;
        try {
            encoded = encodeMcPacket(getConnectionState(), packet);
        } catch (Exception e) {
            logger.error("Encoding packet:", e);
            return;
        }
        save(encoded);
    }

    public void save(Packet packet) {
        if (!acceptingPackets) {
            return;
        }
        // If we're not on the main thread (i.e. we're on the netty thread), then we need to schedule the saving
        // to happen on the main thread so we can guarantee correct ordering of inbound and inject packets.
        // Otherwise, injected packets may end up further down the packet stream than they were supposed to and other
        // inbound packets which may rely on the injected packet would behave incorrectly when played back.
        if (!mc.isOnThread()) {
            runInPacketOrder(() -> save(packet));
            return;
        }
        try {
            long now = System.currentTimeMillis();
            if (serverWasPaused) {
                timePassedWhilePaused = now - startTime - lastSentPacket;
                serverWasPaused = false;
            }
            int timestamp = (int) (now - startTime - timePassedWhilePaused);
            lastSentPacket = timestamp;
            PacketData packetData = new PacketData(timestamp, packet);
            saveService.submit(() -> {
                try {
                    if (ReplayMod.isMinimalMode()) {
                        // Minimal mode, ReplayStudio might not know our packet ids, so we cannot use it
                        com.github.steveice10.netty.buffer.ByteBuf packetIdBuf = PooledByteBufAllocator.DEFAULT.buffer();
                        com.github.steveice10.netty.buffer.ByteBuf packetBuf = packetData.getPacket().getBuf();
                        try {
                            new ByteBufNetOutput(packetIdBuf).writeVarInt(packetData.getPacket().getId());

                            int packetIdLen = packetIdBuf.readableBytes();
                            int packetBufLen = packetBuf.readableBytes();
                            writeInt(packetOutputStream, (int) packetData.getTime());
                            writeInt(packetOutputStream, packetIdLen + packetBufLen);
                            packetIdBuf.readBytes(packetOutputStream, packetIdLen);
                            packetBuf.getBytes(packetBuf.readerIndex(), packetOutputStream, packetBufLen);
                        } finally {
                            packetIdBuf.release();
                            packetBuf.release();
                        }
                    } else {
                        packetOutputStream.write(packetData);
                    }
                } catch (IOException e) {
                    saveFailure.compareAndSet(null, e);
                    throw new RuntimeException(e);
                }
            });
        } catch(Exception e) {
            logger.error("Writing packet:", e);
        }
    }

    /**
     * Runs the task on the main thread, after every inbound packet received so far has been applied (and saved).
     * Must be called from the netty thread.
     */
    private void runInPacketOrder(Runnable task) {
        // Note that we must use the same queue as regular packets, otherwise stuff will be out of order!
        //#if MC>=12109
        //$$ mc.getPacketApplyBatcher().add(channel.pipeline().get(ClientConnection.class).getPacketListener(), new net.minecraft.network.packet.Packet<>() {
        //$$     @Override
        //$$     public net.minecraft.network.packet.PacketType<? extends net.minecraft.network.packet.Packet<net.minecraft.network.listener.PacketListener>> getPacketType() {
        //$$         return null;
        //$$     }
        //$$     @Override
        //$$     public void apply(net.minecraft.network.listener.PacketListener listener) {
        //$$         task.run();
        //$$     }
        //$$ });
        //#else
        mc.send(task);
        //#endif
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        beginFinish(savingGuiOnDisconnect, false);
    }

    /**
     * Stops recording without closing the live network connection.
     */
    public CompletableFuture<RecordingResult> finishRecording(boolean showSavingGui) {
        beginFinish(showSavingGui, true);
        return finishFuture;
    }

    private void beginFinish(boolean showSavingGui, boolean detachFromPipeline) {
        if (!finishing.compareAndSet(false, true)) {
            return;
        }

        Runnable stopAcceptingPackets = () -> {
            acceptingPackets = false;
            if (detachFromPipeline) {
                if (channel.pipeline().get(DECODED_RECORDER_KEY) != null) {
                    channel.pipeline().remove(DECODED_RECORDER_KEY);
                }
                if (channel.pipeline().get(RAW_RECORDER_KEY) != null) {
                    channel.pipeline().remove(RAW_RECORDER_KEY);
                }
            }
            finishOnWorker(showSavingGui);
        };
        if (channel.eventLoop().inEventLoop()) {
            stopAcceptingPackets.run();
        } else {
            channel.eventLoop().execute(stopAcceptingPackets);
        }
    }

    private void finishOnWorker(boolean showSavingGui) {
        metaData.setDuration((int) lastSentPacket);
        saveMetaData();

        core.runLater(() -> {
            ConnectionEventHandler connectionEventHandler = ReplayModRecording.instance.getConnectionEventHandler();
            if (connectionEventHandler.getPacketListener() == this) {
                connectionEventHandler.reset();
            }
        });

        GuiSavingReplay guiSavingReplay = new GuiSavingReplay(core);
        new Thread(() -> {
            if (showSavingGui) {
                core.runLater(guiSavingReplay::open);
            }

            saveService.shutdown();
            try {
                while (!saveService.awaitTermination(1, TimeUnit.SECONDS)) {
                    // Saving runs off-thread, so waiting here does not stall the client.
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.error("Waiting for save service termination:", e);
                finishFuture.completeExceptionally(e);
                return;
            }
            try {
                packetOutputStream.close();
            } catch (IOException e) {
                logger.error("Failed to close packet output stream:", e);
                saveFailure.compareAndSet(null, e);
            }

            List<Pair<Path, ReplayMetaData>> outputPaths;
            synchronized (replayFile) {
                try {
                    if (!MarkerProcessor.producesAnyOutput(replayFile)) {
                        // Immediately close the saving popup, the user doesn't care about it
                        core.runLater(guiSavingReplay::close);

                        // If we crash right here, on the next start we'll prompt the user for recovery
                        // but we don't really want that, so drop a marker file to skip recovery for this replay.
                        Path noRecoverMarker = outputPath.resolveSibling(outputPath.getFileName() + ".no_recover");
                        Files.createFile(noRecoverMarker);

                        // We still have the replay, so we just save it (at least for a few weeks) in case they change their mind
                        String replayName = FilenameUtils.getBaseName(outputPath.getFileName().toString());
                        Path rawFolder = ReplayMod.instance.folders.getRawReplayFolder();
                        Path rawPath = rawFolder.resolve(outputPath.getFileName());
                        for (int i = 1; Files.exists(rawPath); i++) {
                            rawPath = rawPath.resolveSibling(replayName + "." + i + ".mcpr");
                        }
                        replayFile.saveTo(rawPath.toFile());
                        replayFile.close();

                        // Done, clean up the marker
                        Files.delete(noRecoverMarker);
                        outputPaths = Collections.singletonList(Pair.of(rawPath, metaData));
                        completeFinish(outputPaths, showSavingGui, guiSavingReplay);
                        return;
                    }

                    replayFile.save();
                    replayFile.close();

                    if (core.getSettingsRegistry().get(Setting.AUTO_POST_PROCESS) && !ReplayMod.isMinimalMode()) {
                        outputPaths = MarkerProcessor.apply(outputPath, guiSavingReplay.getProgressBar()::setProgress);
                    } else {
                        outputPaths = Collections.singletonList(Pair.of(outputPath, metaData));
                    }
                } catch (Exception e) {
                    logger.error("Saving replay file:", e);
                    CrashReport crashReport = CrashReport.create(e, "Saving replay file");
                    if (showSavingGui) {
                        core.runLater(() -> Utils.error(logger, VanillaGuiScreen.wrap(mc.currentScreen), crashReport, guiSavingReplay::close));
                    }
                    finishFuture.completeExceptionally(e);
                    return;
                }
            }

            completeFinish(outputPaths, showSavingGui, guiSavingReplay);
        }, "ReplayMod-SaveRecording").start();
    }

    private void completeFinish(List<Pair<Path, ReplayMetaData>> outputPaths, boolean showSavingGui,
                                GuiSavingReplay guiSavingReplay) {
        Throwable failure = saveFailure.get();
        if (failure != null) {
            finishFuture.completeExceptionally(failure);
            return;
        }
        List<Pair<Path, ReplayMetaData>> finishedOutputPaths = outputPaths;
        if (!showSavingGui) {
            try {
                finishedOutputPaths = publishFinishedReplays(outputPaths);
            } catch (IOException e) {
                logger.error("Failed to publish finished replay:", e);
                finishFuture.completeExceptionally(e);
                return;
            }
        }
        finishFuture.complete(new RecordingResult(finishedOutputPaths));
        if (showSavingGui) {
            core.runLater(() -> guiSavingReplay.presentRenameDialog(outputPaths));
        }
    }

    private List<Pair<Path, ReplayMetaData>> publishFinishedReplays(
            List<Pair<Path, ReplayMetaData>> outputPaths) throws IOException {
        Path recordingFolder = core.folders.getRecordingFolder().toAbsolutePath().normalize();
        Path replayFolder = core.folders.getReplayFolder().toAbsolutePath().normalize();
        List<Pair<Path, ReplayMetaData>> published = new java.util.ArrayList<>(outputPaths.size());
        String recordingName = FilenameUtils.getBaseName(outputPath.getFileName().toString());
        String publishName = this.publishName;

        for (Pair<Path, ReplayMetaData> output : outputPaths) {
            Path source = output.getKey().toAbsolutePath().normalize();
            if (!recordingFolder.equals(source.getParent())) {
                published.add(output);
                continue;
            }

            String replayName = FilenameUtils.getBaseName(source.getFileName().toString());
            if (publishName != null && replayName.startsWith(recordingName)) {
                // Keeps the suffix by which the marker processor tells the parts of a split recording apart
                replayName = publishName + replayName.substring(recordingName.length());
            }
            Path destination = Utils.replayNameToPath(replayFolder, replayName);
            for (int i = 1; Files.exists(destination); i++) {
                destination = Utils.replayNameToPath(replayFolder, replayName + " (" + i + ")");
            }
            Files.move(source, destination);
            logger.info("Published finished replay {} to {}", source, destination);
            published.add(Pair.of(destination, output.getValue()));
        }
        return published;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        NetworkState connectionState = getConnectionState();

        Packet packet = null;
        if (msg instanceof ByteBuf) {
            // for regular connections, we're expecting to observe `ByteBuf`s here
            ByteBuf buf = (ByteBuf) msg;
            if (buf.readableBytes() > 0) {
                packet = decodePacket(connectionState, buf);
            }
        } else if (msg instanceof net.minecraft.network.Packet) {
            // for integrated server connections MC is passing the packet objects directly, so we need to encode them
            // ourselves to be able to store them
            //#if MC>=12006
            //$$ // No longer applies. MC now encodes packets even for the integrated server connection.
            //#else
            //#if MC>=11904
            //#if MC>=12002
            //$$ PacketBundleHandler bundleHandler = ctx.channel().attr(ClientConnection.CLIENTBOUND_PROTOCOL_KEY).get().getBundler();
            //#else
            //$$ PacketBundleHandler bundleHandler = ctx.channel().attr(PacketBundleHandler.KEY).get().getBundler(NetworkSide.CLIENTBOUND);
            //#endif
            //$$ List<Packet> packets = new ArrayList<>(1);
            //$$ bundleHandler.forEachPacket((net.minecraft.network.packet.Packet<?>) msg, unbundledPacket -> {
            //$$     try {
            //$$         packets.add(encodeMcPacket(connectionState, unbundledPacket));
            //$$     } catch (Exception e) {
            //$$         throw new RuntimeException(e);
            //$$     }
            //$$ });
            //$$ if (packets.size() > 1) {
            //$$     packets.forEach(this::save);
            //$$     super.channelRead(ctx, msg);
            //$$     return;
            //$$ }
            //$$ packet = packets.isEmpty() ? null : packets.get(0);
            //#else
            packet = encodeMcPacket(connectionState, (net.minecraft.network.Packet) msg);
            //#endif
            //#endif
        }

        currentRawPacket = packet;
        try {
            super.channelRead(ctx, msg);
        } finally {
            if (currentRawPacket != null) {
                currentRawPacket.release();
                currentRawPacket = null;
            }
        }
    }

    private NetworkState getConnectionState() {
        //#if MC>=12006
        //$$ var decoderHandler = (DecoderHandlerAccessor<?>) channel.pipeline().get(DecoderHandler.class);
        //$$ if (decoderHandler == null) {
        //$$     return NetworkPhase.LOGIN;
        //$$ }
        //$$ return decoderHandler.getState().id();
        //#elseif MC>=12002
        //$$ AttributeKey<NetworkState.PacketHandler<?>> key = ClientConnection.CLIENTBOUND_PROTOCOL_KEY;
        //$$ return channel.attr(key).get().getState();
        //#else
        AttributeKey<NetworkState> key = ClientConnection.ATTR_KEY_PROTOCOL;
        return channel.attr(key).get();
        //#endif
    }

    private Packet encodeMcPacket(NetworkState connectionState, net.minecraft.network.Packet packet) throws Exception {
        //#if MC>=12006
        //$$ var byteBuf = Unpooled.buffer();
        //$$ try {
        //$$     NetworkState<?> state;
        //$$     if (connectionState == NetworkPhase.LOGIN) {
        //$$         // Special case for our initial LoginSuccess packet which we only save after the pipeline has already
        //$$         // started to transition to the next phase, so we can't just use its DecoderHandler (and luckily we
        //$$         // also don't need it).
        //$$         state = LoginStates.S2C;
        //$$     } else {
        //$$         state = ((DecoderHandlerAccessor<?>) channel.pipeline().get(DecoderHandler.class)).getState();
        //$$     }
        //$$     state.codec().encode(byteBuf, packet);
        //$$     return decodePacket(state.id(), byteBuf);
        //$$ } finally {
        //$$     byteBuf.release();
        //$$ }
        //#else
        //#if MC>=10800
        //#if MC>=12002
        //$$ // Special case for our initial LoginSuccess packet which we only save after the pipeline has already
        //$$ // started to transition to the next phase
        //$$ if (packet instanceof LoginSuccessS2CPacket) {
        //$$     connectionState = NetworkState.LOGIN;
        //$$ }
        //#endif
        Integer packetId = connectionState.getPacketId(NetworkSide.CLIENTBOUND, packet);
        //#else
        //$$ Integer packetId = (Integer) connectionState.func_150755_b().inverse().get(packet.getClass());
        //#endif
        if (packetId == null) {
            throw new IOException("Unknown packet type:" + packet.getClass());
        }
        ByteBuf byteBuf = Unpooled.buffer();
        try {
            packet.write(new PacketByteBuf(byteBuf));
            return new Packet(
                    MCVer.getPacketTypeRegistry(connectionState),
                    packetId,
                    com.github.steveice10.netty.buffer.Unpooled.wrappedBuffer(
                            byteBuf.array(),
                            byteBuf.arrayOffset(),
                            byteBuf.readableBytes()
                    )
            );
        } finally {
            byteBuf.release();
        }
        //#endif
    }

    public static Packet decodePacket(NetworkState connectionState, ByteBuf buf) {
        PacketByteBuf packetBuf = new PacketByteBuf(buf.slice());
        int packetId = packetBuf.readVarInt();
        byte[] bytes = new byte[packetBuf.readableBytes()];
        packetBuf.readBytes(bytes);
        return new Packet(
                MCVer.getPacketTypeRegistry(connectionState),
                packetId,
                com.github.steveice10.netty.buffer.Unpooled.wrappedBuffer(bytes)
        );
    }

    public void addMarker(String name) {
        addMarker(name, (int) getCurrentDuration());
    }

    public void addMarker(String name, int timestamp) {
        Entity view = mc.getCameraEntity();

        Marker marker = new Marker();
        marker.setName(name);
        marker.setTime(timestamp);
        if (view != null) {
            marker.setX(view.getX());
            marker.setY(view.getY());
            marker.setZ(view.getZ());
            marker.setYaw(view.yaw);
            marker.setPitch(view.pitch);
        }
        // Roll is always 0
        saveService.submit(() -> {
            synchronized (replayFile) {
                try {
                    Set<Marker> markers = replayFile.getMarkers().or(HashSet::new);
                    markers.add(marker);
                    replayFile.writeMarkers(markers);
                } catch (IOException e) {
                    logger.error("Writing markers:", e);
                    saveFailure.compareAndSet(null, e);
                }
            }
        });
    }

    public long getCurrentDuration() {
        return lastSentPacket;
    }

    public void setServerWasPaused() {
        this.serverWasPaused = true;
    }

    public ResourcePackRecorder getResourcePackRecorder() {
        return resourcePackRecorder;
    }

    public Channel getChannel() {
        return channel;
    }

    /**
     * Must be called before the recorder is attached to the channel pipeline.
     */
    public void setInboundPacketFilter(InboundPacketFilter inboundPacketFilter) {
        this.inboundPacketFilter = inboundPacketFilter;
    }

    /**
     * Whether the saving/rename GUI is shown when the connection closes. Without it, the recording is moved to the
     * replay folder directly, like {@code finishRecording(false)}. Must be called before the recorder is attached.
     */
    public void setSavingGuiOnDisconnect(boolean savingGuiOnDisconnect) {
        this.savingGuiOnDisconnect = savingGuiOnDisconnect;
    }

    /**
     * Names the finished replay, instead of after the time the recording started. Only applies when the recording is
     * moved to the replay folder directly; the saving/rename GUI leaves naming to the player. May be called from any
     * thread until the recording has finished saving.
     */
    public void setReplayName(String replayName) {
        this.publishName = replayName;
    }

    public class DecodedPacketListener extends ChannelDuplexHandler {
        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {

            if (msg instanceof LoginHelloS2CPacket) {
                super.channelRead(ctx, msg);
                return;
            }
            if (msg instanceof LoginCompressionS2CPacket) {
                super.channelRead(ctx, msg);
                return;
            }

            InboundPacketFilter filter = inboundPacketFilter;
            if (filter != null && !stoppedByFilter) {
                InboundPacketFilter.Verdict verdict = filter.inspect(PacketListener.this, msg);
                if (verdict == InboundPacketFilter.Verdict.STOP) {
                    stoppedByFilter = true;
                    runInPacketOrder(() -> {
                        acceptingPackets = false;
                        filter.stopped(PacketListener.this);
                    });
                }
                if (verdict != InboundPacketFilter.Verdict.RECORD) {
                    super.channelRead(ctx, msg);
                    return;
                }
            }
            if (stoppedByFilter) {
                super.channelRead(ctx, msg);
                return;
            }

            //#if MC>=12106
            //$$ // The locator bar is not part of replays, see BAD_PACKETS in FullReplaySender
            //$$ if (msg instanceof WaypointS2CPacket) {
            //$$     super.channelRead(ctx, msg);
            //$$     return;
            //$$ }
            //#endif

            //#if MC<10904
            //$$ if (msg instanceof S46PacketSetCompressionLevel) {
            //$$     super.channelRead(ctx, msg);
            //$$     return;
            //$$ }
            //#endif

            if (msg instanceof CustomPayloadS2CPacket) {
                CustomPayloadS2CPacket packet = (CustomPayloadS2CPacket) msg;
                if (Restrictions.PLUGIN_CHANNEL.equals(packet.getChannel())) {
                    save(new DisconnectS2CPacket(new LiteralText("Please update to view this replay.")));
                }
            }

            //#if MC>=12002
            //$$ if (msg instanceof EntitySpawnS2CPacket packet && packet.getEntityType() == EntityType.PLAYER) {
            //$$     UUID uuid = packet.getUuid();
            //#else
            if (msg instanceof PlayerSpawnS2CPacket) {
                //#if MC>=10800
                UUID uuid = ((PlayerSpawnS2CPacket) msg).getPlayerUuid();
                //#else
                //$$ UUID uuid = ((S0CPacketSpawnPlayer) msg).func_148948_e().getId();
                //#endif
            //#endif
                Set<String> uuids = new HashSet<>(Arrays.asList(metaData.getPlayers()));
                uuids.add(uuid.toString());
                metaData.setPlayers(uuids.toArray(new String[uuids.size()]));
                saveMetaData();
            }

            if (msg instanceof ResourcePackSendS2CPacket) {
                ClientConnection connection = ctx.pipeline().get(ClientConnection.class);
                save(resourcePackRecorder.handleResourcePack(connection, (ResourcePackSendS2CPacket) msg));
                //#if MC>=12003
                //$$ super.channelRead(ctx, msg);
                //#endif
                return;
            }

            //#if MC>=12006
            //$$ // Special case: We need to inject another packet before this one, and we can only construct that
            //$$ // packet on the main thread, so we'll skip saving this packet here and then manually re-add it after
            //$$ // that other packet has been injected.
            //$$ // See MixinNetHandlerConfigClient.
            //$$ if (msg instanceof ReadyS2CPacket) {
            //$$     super.channelRead(ctx, msg);
            //$$     return;
            //$$ }
            //#endif

            if (currentRawPacket != null) {
                save(currentRawPacket);
                currentRawPacket = null;
            }

            super.channelRead(ctx, msg);
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            //#if MC>=12006
            //$$ if (msg instanceof NetworkStateTransitions.DecoderTransitioner) {
            //$$     // We need our DecodedPacketListener to stay right behind the decoder, however MC will on network state
            //$$     // transitions insert the bundler in the middle, so we need to re-position our handler in that case.
            //$$     msg = ((NetworkStateTransitions.DecoderTransitioner) msg).andThen(context -> {
            //$$         context.pipeline().remove(this);
            //$$         context.pipeline().addAfter(DECODER_KEY, DECODED_RECORDER_KEY, new DecodedPacketListener());
            //$$     });
            //$$ }
            //#endif

            super.write(ctx, msg, promise);
        }
    }

    /**
     * Lets version-specific code exclude packets from recordings or end a recording right before a packet, without
     * any of that packet (or later ones) ending up in the replay.
     */
    public interface InboundPacketFilter {
        /**
         * Called on the netty thread for every decoded inbound packet of an active recording.
         */
        Verdict inspect(PacketListener listener, Object packet);

        /**
         * Called on the main thread after a {@link Verdict#STOP} verdict, once every packet received before the
         * stopping packet has been saved. The recorder no longer accepts packets at this point but still has to be
         * finished by the caller.
         */
        void stopped(PacketListener listener);

        enum Verdict {
            RECORD,
            /** Do not record this packet. */
            SKIP,
            /** Stop recording; neither this packet nor any later one is recorded. */
            STOP,
        }
    }
}
