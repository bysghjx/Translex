package top.iencand.translex.client.rune;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import java.util.ArrayList;
import java.util.List;

/** Original three-dimensional blooms for clients without the optional flower models. */
final class FlowerGeometry {
    private record Block(float x, float y, float z, float w, float h, float d, int color) {}
    private static final List<Block> STEM = List.of(
            new Block(-.55f,0,-.55f,1.1f,8.3f,1.1f,0x4b9951),
            new Block(-2.8f,2,-.65f,2.65f,1.3f,1.55f,0x419750),
            new Block(-4,3,-.65f,2.4f,1.1f,1.55f,0x6bbf55),
            new Block(.2f,4,-.7f,2.1f,1.25f,1.7f,0x6dc65d),
            new Block(1.7f,5,-1.2f,1.8f,1.35f,1.6f,0x8ad967));
    private static final List<List<Block>> HEADS = List.of(
            List.of(new Block(-2,8,-2,4,5,4,0x9278e6), new Block(-2.7f,9,-1.5f,5.4f,3,3,0xb092ff),
                    new Block(-1.5f,9,-2.7f,3,3,5.4f,0xb499ff), new Block(-1,13,-1,2,1,2,0xe8cdff)),
            List.of(new Block(-1,7.8f,-1,2,4.1f,2,0xff77b2), new Block(-2,9,-2,4,3,4,0xff99c6),
                    new Block(-2.6f,11,-1,5.2f,2,2,0xffb7da), new Block(-1,11,-2.6f,2,2,5.2f,0xffafcb)),
            daisy(0xffbc2c, 0xffde4e, 4.5f), daisy(0xfff8e8, 0xffffff, 3.1f),
            List.of(new Block(-1.6f,8,-1.6f,3.2f,4,3.2f,0xff633c), new Block(-2.2f,9,-1,1,4,2,0xff8960),
                    new Block(1.2f,9,-1,1,4,2,0xff7742), new Block(-1,10,-2.2f,2,2.5f,4.4f,0xffad69),
                    new Block(-.8f,12,-.8f,1.6f,1,1.6f,0xffff8b)));

    private FlowerGeometry() {}

    private static List<Block> daisy(int dark, int light, float radius) {
        var parts = new ArrayList<Block>();
        parts.add(new Block(-1.45f, 7.8f, -1.45f, 2.9f, 2, 2.9f, 0xf69922));
        parts.add(new Block(-1.15f, 9.8f, -1.15f, 2.3f, .55f, 2.3f, 0xffdf56));
        for (int i = 0; i < 8; i++) {
            float x = (float)Math.sin(i * Math.PI / 4), z = (float)Math.cos(i * Math.PI / 4);
            float r = radius * .66f;
            parts.add(new Block(x * r - 1, 8.45f, z * r - 1, 2, .95f, 2, dark));
            parts.add(new Block(x * radius - .875f, 9.1f, z * radius - .875f, 1.75f, 1.1f, 1.75f, light));
        }
        return List.copyOf(parts);
    }

    static void draw(PoseStack.Pose pose, VertexConsumer out, int variant) {
        for (var block : STEM) box(pose, out, block);
        if (variant >= 0) for (var block : HEADS.get(variant)) box(pose, out, block);
    }

    private static void box(PoseStack.Pose p, VertexConsumer v, Block b) {
        float x = b.x / 16, y = (b.y - 8) / 16, z = b.z / 16;
        float u = x + b.w / 16, w = y + b.h / 16, d = z + b.d / 16;
        int top = 0xff000000 | b.color, face = shade(b.color, 225), side = shade(b.color, 189), base = shade(b.color, 148);
        v.addVertex(p,x,w,z).setColor(top); v.addVertex(p,x,w,d).setColor(top);
        v.addVertex(p,u,w,d).setColor(top); v.addVertex(p,u,w,z).setColor(top);
        v.addVertex(p,x,y,z).setColor(base); v.addVertex(p,u,y,z).setColor(base);
        v.addVertex(p,u,y,d).setColor(base); v.addVertex(p,x,y,d).setColor(base);
        v.addVertex(p,x,y,d).setColor(face); v.addVertex(p,u,y,d).setColor(face);
        v.addVertex(p,u,w,d).setColor(face); v.addVertex(p,x,w,d).setColor(face);
        v.addVertex(p,u,y,z).setColor(face); v.addVertex(p,x,y,z).setColor(face);
        v.addVertex(p,x,w,z).setColor(face); v.addVertex(p,u,w,z).setColor(face);
        v.addVertex(p,u,y,d).setColor(side); v.addVertex(p,u,y,z).setColor(side);
        v.addVertex(p,u,w,z).setColor(side); v.addVertex(p,u,w,d).setColor(side);
        v.addVertex(p,x,y,z).setColor(side); v.addVertex(p,x,y,d).setColor(side);
        v.addVertex(p,x,w,d).setColor(side); v.addVertex(p,x,w,z).setColor(side);
    }

    private static int shade(int color, int amount) {
        return 0xff000000 | ((color >> 16 & 255) * amount >> 8) << 16
                | ((color >> 8 & 255) * amount >> 8) << 8 | ((color & 255) * amount >> 8);
    }
}
