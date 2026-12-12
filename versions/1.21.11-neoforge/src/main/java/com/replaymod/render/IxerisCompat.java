package com.replaymod.render;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static com.replaymod.render.ReplayModRender.LOGGER;

/**
 * Ixeris polls window events on a thread of its own and hands them to the render thread once per iteration of the
 * vanilla game loop. That loop does not run while a video is being rendered, so the events have to be fetched from
 * the render loop instead for the progress screen to react to mouse and keyboard.
 * <p>
 * Ixeris is not a compile-time dependency and may be absent.
 */
public final class IxerisCompat {
    private static final Method REPLAY_QUEUE = findReplayQueue();

    private IxerisCompat() {
    }

    private static Method findReplayQueue() {
        Class<?> dispatcher;
        try {
            dispatcher = Class.forName("me.decce.ixeris.core.threading.RenderThreadDispatcher");
        } catch (ClassNotFoundException e) {
            return null; // not installed
        }
        try {
            return dispatcher.getMethod("replayQueue");
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("Failed to hook into Ixeris, input will not be handled while rendering", e);
            return null;
        }
    }

    /** Runs the window events which have arrived since the last call, as vanilla does when it polls for them. */
    public static void deliverInput() {
        if (REPLAY_QUEUE == null) {
            return;
        }
        try {
            REPLAY_QUEUE.invoke(null);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new RuntimeException(cause);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }
}
