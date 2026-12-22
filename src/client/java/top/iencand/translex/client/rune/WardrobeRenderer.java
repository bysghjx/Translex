package top.iencand.translex.client.rune;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;

/** One depth buffer for the avatar, the 3D items and the effect sprites. */
final class WardrobeRenderer extends PictureInPictureRenderer<WardrobeRenderer.Frame> {
    record Quad(float x, float y, float z, float size, float u0, float u1, float v0, float v1, int color) {}

    record Frame(int x0, int y0, int x1, int y1, float scale, ScreenRectangle bounds,
                 AvatarRenderState avatar, List<LocalRuneModels.Draw> models,
                 Map<Identifier, List<Quad>> sprites, Vec3 origin, float yaw, float pitch, float centerY)
            implements PictureInPictureRenderState {
        @Override public ScreenRectangle scissorArea() { return bounds; }
    }

    private final EntityRenderDispatcher entities;

    static void register() {
        PictureInPictureRendererRegistry.register(context -> new WardrobeRenderer(context.minecraft()));
    }

    private WardrobeRenderer(Minecraft client) {
        entities = client.getEntityRenderDispatcher();
    }

    @Override public Class<Frame> getRenderStateClass() { return Frame.class; }
    @Override protected String getTextureLabel() { return "Translex rune wardrobe"; }
    @Override protected float getTranslateY(int height, int guiScale) { return height * 0.5f; }

    @Override protected void renderToTexture(Frame frame, PoseStack pose, SubmitNodeCollector collector) {
        Minecraft.getInstance().gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
        var camera = new CameraRenderState();
        var view = new Quaternionf().rotateX((float) -Math.toRadians(frame.pitch))
                .rotateY((float) Math.toRadians(frame.yaw));
        var inverse = new Quaternionf(view).conjugate();
        camera.orientation = new Quaternionf(inverse).rotateY((float) Math.PI);
        pose.pushPose();
        try {
            pose.rotateDegrees(Axis.ZP, 180f);
            pose.rotate(view);
            pose.translate(0f, -frame.centerY, 0f);
            entities.submit(frame.avatar, camera, 0, 0, 0, pose, collector);
            LocalRuneModels.submit(frame.models, frame.origin, pose, collector);
            // Render every sprite in camera-facing axes while preserving its actual depth.
            float[] x = axes(inverse, 1, 0), y = axes(inverse, 0, 1);
            frame.sprites.forEach((atlas, points) -> collector.submitCustomGeometry(pose, RenderTypes.text(atlas),
                    (matrix, vertices) -> {
                        for (Quad point : points) billboard(matrix, vertices, point, x, y);
                    }));
        } finally {
            pose.popPose();
        }
    }

    private static float[] axes(Quaternionf q, float x, float y) {
        var v = new Vector3f(x, y, 0).rotate(q);
        return new float[]{v.x, v.y, v.z};
    }

    private static void billboard(PoseStack.Pose pose, VertexConsumer out, Quad q, float[] right, float[] up) {
        vertex(pose, out, q, right, up, 1, 1, q.u0, q.v0);
        vertex(pose, out, q, right, up, 1, -1, q.u0, q.v1);
        vertex(pose, out, q, right, up, -1, -1, q.u1, q.v1);
        vertex(pose, out, q, right, up, -1, 1, q.u1, q.v0);
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer out, Quad q, float[] right, float[] up,
                               float sx, float sy, float u, float v) {
        out.addVertex(pose, q.x + q.size * (right[0] * sx + up[0] * sy),
                q.y + q.size * (right[1] * sx + up[1] * sy),
                q.z + q.size * (right[2] * sx + up[2] * sy))
                .setColor(q.color).setUv(u, v).setLight(LightCoordsUtil.FULL_BRIGHT);
    }
}
