package top.iencand.translex.client.translate;

import java.util.concurrent.Executor;
import net.minecraft.client.Minecraft;

/** Adapts Minecraft's client-thread task queue to the standard Executor contract. */
final class MinecraftMainThreadExecutor implements Executor {
    @Override
    public void execute(Runnable command) {
        Minecraft.getInstance().execute(command);
    }
}
