package org.ywzj.rvp.client.particle;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 把一个独立盖骨上的出口侧三角面切成若干片。烘焙只在资源重载时做，面和 UV 同步裁剪。 */
record RVP_PodCoverMesh(String bone, ResourceLocation texture, float halfWidth, float halfHeight,
                        List<List<Piece>> layouts) {
    // 位置为相对出口中心的游戏格，UV 是原车贴图坐标。每三个顶点组成一个三角形。
    record Point(float x, float y, float u, float v) {
        Point interpolate(Point b, float t) {
            return new Point(x + t * (b.x - x), y + t * (b.y - y), u + t * (b.u - u), v + t * (b.v - v));
        }
    }
    // 碎片绕投影面积质心翻滚，避免窄长碎片绕盖心甩动。
    record Piece(float x, float y, List<Point> vertices) {}

    static RVP_PodCoverMesh bake(JsonObject bone, ResourceLocation texture, boolean rectangle,
                                  int front, float texWidth, float texHeight) {
        String name = bone.get("name").getAsString();
        var mesh = bone.getAsJsonObject("poly_mesh");
        if (mesh == null) throw new IllegalArgumentException("端盖骨缺少 poly_mesh: " + name);
        boolean normalized = mesh.has("normalized_uvs") && mesh.get("normalized_uvs").getAsBoolean();
        var positions = mesh.getAsJsonArray("positions");
        var uvs = mesh.getAsJsonArray("uvs");
        float[] x = new float[positions.size()], y = new float[x.length], z = new float[x.length];
        float tip = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < x.length; i++) {
            var v = positions.get(i).getAsJsonArray();
            x[i] = -front * v.get(0).getAsFloat() / 16;
            y[i] = v.get(1).getAsFloat() / 16;
            z[i] = front * v.get(2).getAsFloat() / 16;
            tip = Math.max(tip, z[i]);
        }
        // 在纵向最大的间隙处分离前后盖。只有明显分离的两簇才切开，保留单盖的凸面和包边。
        float[] depth = z.clone();
        java.util.Arrays.sort(depth);
        float gap = .20f, cut = Float.NEGATIVE_INFINITY;
        for (int i = 1; i < depth.length; i++) {
            if (depth[i] - depth[i - 1] > gap) {
                gap = depth[i] - depth[i - 1];
                cut = depth[i];
            }
        }
        float left = Float.MAX_VALUE, bottom = Float.MAX_VALUE, right = -left, top = -bottom;
        for (int i = 0; i < x.length; i++) {
            if (z[i] < cut) continue;
            left = Math.min(left, x[i]); right = Math.max(right, x[i]);
            bottom = Math.min(bottom, y[i]); top = Math.max(top, y[i]);
        }
        float w = (right - left) / 2, h = (top - bottom) / 2;
        if (!(w > .001f && h > .001f) || !Float.isFinite(tip)) throw new IllegalArgumentException(name);
        List<List<Point>> faces = new ArrayList<>();
        for (var element : mesh.getAsJsonArray("polys")) {
            var poly = element.getAsJsonArray();
            for (int j = 2; j < poly.size(); j++) {
                List<Point> triangle = new ArrayList<>(3);
                for (int k : new int[] {0, j - 1, j}) {
                    var idx = poly.get(k).getAsJsonArray();
                    int i = idx.get(0).getAsInt();
                    if (z[i] < cut) break;
                    var uv = uvs.get(idx.get(2).getAsInt()).getAsJsonArray();
                    triangle.add(new Point(x[i] - left - w, y[i] - bottom - h,
                            uv.get(0).getAsFloat() / (normalized ? 1 : texWidth),
                            1 - uv.get(1).getAsFloat() / (normalized ? 1 : texHeight)));
                }
                // Meshy 的 X 轴镜像在此已恢复。排除内面、零面积边墙及三角形复制的第四点。
                if (triangle.size() == 3 && area(triangle.get(0), triangle.get(1), triangle.get(2)) > 1e-9f)
                    faces.add(triangle);
            }
        }
        if (faces.isEmpty()) throw new IllegalArgumentException("出口未找到朝外的面: " + name);
        int count = Math.max(4, Math.min(9, 4 + Math.round(2.1f * (w + h))));
        List<List<Piece>> variants = new ArrayList<>();
        // 少量固定切法，实际发射时用弹体编号抽取，客户端之间不依赖随机数消费顺序。
        for (int i = 0; i < 3; i++)
            variants.add(fracture(faces, w, h, rectangle, count, new Random(31L * name.hashCode() + i)));
        return new RVP_PodCoverMesh(name, texture, w, h, List.copyOf(variants));
    }

    private static float area(Point a, Point b, Point c) {
        return (b.x-a.x) * (c.y-a.y) - (b.y-a.y) * (c.x-a.x);
    }

    // 以微偏心的交点和不等角度的射线切分。矩形在归一化空间切开，长短边均可分到碎片。
    private static List<Piece> fracture(List<List<Point>> faces, float w, float h, boolean rectangle,
                                         int count, Random random) {
        Point center = new Point((random.nextFloat()-.5f)*.32f*w, (random.nextFloat()-.5f)*.32f*h, 0, 0);
        Point[] cuts = new Point[count];
        double phase = random.nextDouble();
        for (int i = 0; i < count; i++) {
            double angle = (i + phase + random.nextDouble() * .38) * Math.PI * 2 / count;
            cuts[i] = new Point(center.x + (float)Math.cos(angle) * (rectangle ? w : 1),
                    center.y + (float)Math.sin(angle) * (rectangle ? h : 1), 0, 0);
        }
        List<Piece> pieces = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            List<Point> vertices = new ArrayList<>();
            float sx = 0, sy = 0, total = 0;
            for (List<Point> face : faces) {
                var clipped = clip(clip(face, center, cuts[i]), cuts[(i+1)%count], center);
                for (int n = 2; n < clipped.size(); n++) {
                    Point a = clipped.get(0), b = clipped.get(n-1), c = clipped.get(n);
                    float weight = area(a, b, c);
                    if (weight <= 1e-9f) continue;
                    total += weight;
                    sx += (a.x + b.x + c.x) * weight;
                    sy += (a.y + b.y + c.y) * weight;
                    vertices.add(a); vertices.add(b); vertices.add(c);
                }
            }
            if (total > 0) pieces.add(new Piece(sx/(3*total), sy/(3*total), List.copyOf(vertices)));
        }
        if (pieces.size() != count) throw new IllegalArgumentException("端盖投影不完整");
        return List.copyOf(pieces);
    }

    private static List<Point> clip(List<Point> polygon, Point a, Point b) {
        if (polygon.isEmpty()) return polygon;
        List<Point> result = new ArrayList<>(5);
        Point prev = polygon.get(polygon.size()-1);
        float from = area(a, b, prev);
        for (Point next : polygon) {
            float to = area(a, b, next);
            if ((from >= 0) != (to >= 0)) result.add(prev.interpolate(next, from / (from - to)));
            if (to >= 0) result.add(next);
            prev = next;
            from = to;
        }
        return result;
    }
}
