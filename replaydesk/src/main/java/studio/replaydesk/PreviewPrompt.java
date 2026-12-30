package studio.replaydesk;

import com.replaymod.lib.de.johni0702.minecraft.gui.element.GuiLabel;
import com.replaymod.lib.de.johni0702.minecraft.gui.function.KeyInput;
import com.replaymod.lib.de.johni0702.minecraft.gui.layout.VerticalLayout;
import com.replaymod.lib.de.johni0702.minecraft.gui.popup.GuiYesNoPopup;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.Colors;
import com.replaymod.replay.gui.overlay.GuiReplayOverlay;

final class PreviewPrompt extends GuiYesNoPopup {
    PreviewPrompt(GuiReplayOverlay overlay, String mode, Runnable back, Runnable preview) {
        super(overlay);
        setBackgroundColor(Colors.DARK_TRANSPARENT);
        getInfo().addElements(new VerticalLayout.Data(0.5),
                new GuiLabel().setI18nText("replaydesk.prompt.mode", mode).setColor(Colors.BLACK),
                new GuiLabel().setI18nText("replaydesk.prompt.message").setColor(Colors.BLACK));
        setYesI18nLabel("replaydesk.prompt.return").onAccept(back);
        setNoI18nLabel("replaydesk.prompt.continue").onReject(preview);
        open();
    }

    void dismiss() { close(); }

    @Override public boolean handleKey(KeyInput key) {
        // Replay's default Escape action clicks the second button.
        if (!key.isEscape()) return super.handleKey(key);
        close();
        return true;
    }
}
