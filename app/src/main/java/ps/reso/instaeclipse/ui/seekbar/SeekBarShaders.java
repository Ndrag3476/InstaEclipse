package ps.reso.instaeclipse.ui.seekbar;

/**
 * The seek bar designs as GPU shaders (AGSL, Android 13 and up). The characters are real 3D models
 * described by distance fields and lit by the same small studio (key light, sky, rim, soft shadow),
 * so they turn, lean and squash like objects; the light designs are procedural.
 *
 * House rules: one idea and a palette of three or four colours per design, silhouette first, and the
 * character's own body answers the finger. No glow for its own sake, no expanding rings, no sparkles.
 *
 * Android 13 refuses a program over a size counted with every loop unrolled, so models stay lean and
 * the CAT model is near the limit. Never nest a helper inside itself, like over(x, over(y, z)): some Skia builds inline it wrongly.
 *
 * Every design is one program: {@link #LIB} + its own text, where {@code //@studio} pulls in the 3D
 * renderer after the model it draws. Space: 1 unit = {@code uU} pixels, x = 0 at the playhead,
 * y = 0 on the track, y up. Output is premultiplied.
 */
final class SeekBarShaders {

    private SeekBarShaders() {}

    static final String LIB = """
        uniform float2 uO;      // playhead x and track y, px
        uniform float2 uLR;     // track start and end, px
        uniform float uU;       // pixels per unit
        uniform float uT;       // seconds
        uniform float uTouch;   // 0..1 held (sprung)
        uniform float uSpd;     // 0..1 scrub speed
        uniform float uYaw;     // 1 facing right, -1 facing left (sprung)
        uniform float uLean;    // tilt from acceleration, radians (sprung)
        uniform float uWalk;    // distance travelled, units
        uniform float uStep;    // distance walked in either direction, capped at a run, units
        uniform float uHold;    // seconds spent held, for rates that rise under the finger
        uniform float uPlay;    // 0..1 moving at all
        uniform float uPop;     // entry scale (sprung)
        uniform float uBlink;   // 1 = eyes shut
        uniform float uFrom;    // where the finger came down, units from the playhead (sprung back to 0)
        uniform float4 uTint;   // the reel's own colour, and how much of it to use

        float sat(float x) { return clamp(x, 0.0, 1.0); }
        float sq(float x) { return x * x; }
        float3 sat3(float3 x) { return clamp(x, 0.0, 1.0); }
        float h1(float n) { return fract(sin(n * 127.1 + 3.7) * 4375.85); }
        float h2(float2 p) { p = fract(p * float2(0.1031, 0.1130)); p += dot(p, p.yx + 33.33); return fract((p.x + p.y) * p.x * 17.0); }
        float noise(float2 p) {
            float2 i = floor(p), f = fract(p); f = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
            return mix(mix(h2(i), h2(i + float2(1, 0)), f.x), mix(h2(i + float2(0, 1)), h2(i + float2(1, 1)), f.x), f.y);
        }
        float fbm(float2 p) {
            float a = 0.5, s = 0.0;
            for (int i = 0; i < 4; i++) { s += a * noise(p); p = float2(1.6 * p.x + 1.2 * p.y, -1.2 * p.x + 1.6 * p.y) + 7.3; a *= 0.5; }
            return s;
        }
        float smin(float a, float b, float k) { float h = max(k - abs(a - b), 0.0) / k; return min(a, b) - h * h * k * 0.25; }
        float smax(float a, float b, float k) { return -smin(-a, -b, k); }
        float2 rot(float2 p, float a) { float c = cos(a), s = sin(a); return float2(c * p.x - s * p.y, s * p.x + c * p.y); }
        float ell(float3 p, float3 r) { float k = length(p / r); return k * (k - 1.0) / max(length(p / (r * r)), 1e-4); }
        float cap(float3 p, float3 a, float3 b, float ra, float rb) {
            float3 pa = p - a, ba = b - a; float h = sat(dot(pa, ba) / dot(ba, ba));
            return length(pa - ba * h) - mix(ra, rb, h);
        }
        float4 over(float4 a, float4 b) { return a + b * (1.0 - a.a); }
        float4 ink(float3 c, float a) { a = sat(a); return float4(c * a, a); }
        // Light without a dark edge: bright where it is strong, clear where it is not.
        float4 light(float3 c) { c = 1.0 - exp(-max(c, 0.0)); return float4(c, max(c.r, max(c.g, c.b))); }
        float cov(float d) { return sat(0.5 - d * uU); }
        // Distance to the track between two x positions with half thickness w.
        float bar(float2 p, float a, float b, float w) { p.x -= clamp(p.x, a + w, max(b - w, a + w)); return length(p) - w; }
        // The played part in the reel's colour: its hue, at about the brightness the design was drawn with.
        float3 tint(float3 c) {
            float3 w = float3(0.30, 0.59, 0.11);
            return mix(c, sat3(uTint.rgb * (min(1.35 * dot(c, w) + 0.05, 0.72) + 0.05) / (dot(uTint.rgb, w) + 0.05)), uTint.a);
        }
        float xl() { return (uLR.x - uO.x) / uU; }
        float xr() { return (uLR.y - uO.x) / uU; }
        // The quiet part of every bar: a soft shadow so it reads on bright video, then a thin glassy line.
        float4 rail(float2 p, float w) {
            float d = bar(p, xl(), xr(), w);
            float4 c = ink(float3(0.0), 0.26 * exp(-max(d, 0.0) * 0.9));
            return over(ink(float3(1.0), cov(d) * 0.30), c);
        }
        float3x3 pose(float yaw, float pitch, float roll) {
            float cy = cos(yaw), sy = sin(yaw), cp = cos(pitch), sp = sin(pitch), cr = cos(roll), sr = sin(roll);
            float3x3 Y = float3x3(cy, 0, sy, 0, 1, 0, -sy, 0, cy);
            float3x3 P = float3x3(1, 0, 0, 0, cp, -sp, 0, sp, cp);
            float3x3 Z = float3x3(cr, -sr, 0, sr, cr, 0, 0, 0, 1);
            return Y * P * Z;
        }
        """;

    /** The studio: marches the model {@code map(p, id)} and lights {@code mat(p, id)} (rgb, gloss). */
    static final String STUDIO = """
        float4 model(float2 q, float3x3 R, float3 pivot, float rad, float id, float3 bounce) {
            if (dot(q, q) > rad * rad) return float4(0.0);
            float3 rd = R * float3(0, 0, -1), ro = R * float3(q, rad) + pivot;
            float t = 0.0, md = 1e3, mt = 0.0;
            for (int i = 0; i < 48; i++) {
                float d = map(ro + rd * t, id);
                if (d < md) { md = d; mt = t; }
                if (d < 0.012 || t > rad * 2.0) break;
                t += d * 0.85;
            }
            float a = 1.0 - smoothstep(0.0, 1.3 / uU, md - 0.012);
            if (a <= 0.0) return float4(0.0);
            float3 p = ro + rd * mt;
            float2 e = float2(0.06, -0.06);
            float3 n = normalize(e.xyy * map(p + e.xyy, id) + e.yyx * map(p + e.yyx, id) + e.yxy * map(p + e.yxy, id) + e.xxx * map(p + e.xxx, id));
            float3 w = n * R;                                   // the normal as the viewer sees it
            float3 key = normalize(float3(-0.42, 0.72, 0.55)), kl = R * key;
            float4 m = mat(p, id); float3 alb = m.rgb * m.rgb;
            float sh = 1.0, st = 0.5;
            for (int i = 0; i < 9; i++) { float d = map(p + n * 0.15 + kl * st, id); sh = min(sh, 5.0 * d / st); st += clamp(d, 0.35, 2.0); if (sh < 0.02) break; }
            sh = smoothstep(0.0, 1.0, sat(sh));
            float ao = sat(0.35 + 0.65 * (map(p + n * 1.1, id) / 1.1)) * sat(0.5 + 0.5 * map(p + n * 2.6, id) / 2.6);
            float nl = dot(w, key), dif = sat(nl) * sh, wrap = sat(nl * 0.55 + 0.45);
            float fr = pow(1.0 - sat(w.z), 3.0);
            float3 col = alb * (float3(2.5, 2.3, 2.05) * dif + float3(0.42, 0.50, 0.68) * (0.45 + 0.55 * w.y) * ao + bounce * sat(0.45 - 0.65 * w.y) * ao);
            col += alb * alb * float3(1.0, 0.55, 0.42) * wrap * (1.0 - dif) * 0.85;     // light bleeding through soft material
            float3 hv = normalize(key + float3(0, 0, 1));
            col += m.a * pow(sat(dot(w, hv)), 70.0) * 2.4 * sh;
            float3 rf = reflect(float3(0, 0, -1), w);
            float box = smoothstep(0.55, 0.75, rf.y) * smoothstep(0.75, 0.45, abs(rf.x + 0.12));
            col += m.a * (0.04 + 0.96 * fr) * (box * 1.5 + 0.35 * float3(0.6, 0.75, 1.0) * sat(rf.y + 0.4)) * ao;
            col += (alb * 0.7 + 0.3) * float3(0.75, 0.88, 1.0) * fr * sat(0.35 + 0.8 * w.x + 0.35 * w.y) * 1.1 * ao; // rim
            col = col * (2.2 * col + 0.05) / (col * (2.1 * col + 0.62) + 0.14);
            return float4(sqrt(sat3(col)) * a, a);
        }
        """;

    // ---- the characters -------------------------------------------------------------------------

    static final String DUCK = """
        float map(float3 p, float id) {
            float az = abs(p.z), lift = uTouch;
            float b = ell(p - float3(-0.6, 4.4, 0), float3(8.0, 5.0, 5.7));
            b = smin(b, cap(p, float3(-6.0, 6.0, 0), float3(-10.2, 9.4, 0), 2.3, 0.7), 3.2);
            b = smin(b, cap(p, float3(3.8, 6.0, 0), float3(5.4, 11.0, 0), 3.4, 3.2), 2.4);
            b = smin(b, length(p - float3(5.8, 12.6, 0)) - 4.9, 1.6);
            float3 wp = float3(p.x + 1.0, p.y - 6.4, az - 5.0);
            float fl = lift * (0.55 + 0.55 * sin(uT * 17.0));
            wp.yz = rot(wp.yz, -fl * 1.3); wp.y -= fl * 1.6;
            wp.xy = rot(wp.xy, 0.22);
            b = smin(b, ell(wp - float3(-0.8, 0, 0.3), float3(5.0, 2.7, 1.25)), 0.7);
            float3 bp = p - float3(10.6, 11.7 + 0.05 * (p.x - 10.6) * (p.x - 10.6), 0);
            b = min(b, smin(ell(bp - float3(0, 0.45, 0), float3(3.5, 0.95, 2.5)), ell(bp - float3(-0.5, -0.75 - 0.5 * lift, 0), float3(2.6, 0.7, 2.0)), 0.25));
            b = min(b, length(float3(p.x - 8.4, (p.y - 13.9), az - 3.0)) - 1.15);
            if (lift > 0.02) {
                float sw = sin(uT * 9.0 + sign(p.z) * 1.2) * 1.3 * lift;
                float3 k = float3(-0.5, 0.6, 2.5), f = float3(-0.5 + sw, 0.6 - 4.2 * lift, 2.6), q = float3(p.xy, az);
                b = min(b, min(cap(q, k, f, 0.62, 0.5), ell(q - f - float3(1.2, -0.2, 0), float3(2.0, 0.5, 1.5))));
            }
            return b;
        }
        float4 mat(float3 p, float id) {
            float az = abs(p.z);
            float3 e = float3(p.x - 8.4, p.y - 13.9, az - 3.0);
            if (length(e) < 1.3) {
                if (uBlink > 0.5) return float4(0.95, 0.70, 0.12, 0.3);
                float g = smoothstep(0.55, 0.40, length(e.xy - float2(0.45, 0.5)));
                return float4(mix(float3(0.07, 0.05, 0.08), float3(1.0), g), 1.0);
            }
            float3 bp = p - float3(10.6, 11.7 + 0.05 * (p.x - 10.6) * (p.x - 10.6), 0);
            if (min(ell(bp - float3(0, 0.45, 0), float3(3.5, 0.95, 2.5)), ell(bp - float3(-0.5, -0.75 - 0.5 * uTouch, 0), float3(2.6, 0.7, 2.0))) < 0.06) return float4(1.0, 0.50 - 0.10 * step(p.y, 11.5), 0.10, 0.7);
            if (p.y < 0.0 && uTouch > 0.02) return float4(1.0, 0.50, 0.10, 0.5);
            float3 c = mix(float3(1.0, 0.72, 0.10), float3(1.0, 0.87, 0.30), smoothstep(1.0, 9.0, p.y));
            c = mix(c, float3(1.0, 0.58, 0.32), 0.55 * smoothstep(1.9, 0.6, length(float3(p.x - 8.3, p.y - 11.6, az - 3.4))));
            return float4(c, 0.38);
        }
        //@studio
        float surf(float x) {
            float amb = 0.38 * sin(x * 0.42 - uT * 2.1) + 0.24 * sin(x * 0.93 + uT * 1.7);
            float wake = exp(min(x, 0.0) * 0.045) * step(x, 0.0) * sin(x * 0.62 + uT * 5.0) * (0.35 * uPlay + 1.1 * uSpd);
            float splash = 1.6 * uTouch * exp(-abs(x) * 0.09) * sin(abs(x) * 0.75 - uT * 9.0);
            return amb + wake * min(1.0, -x * 0.12) + splash;
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), s = surf(p.x), dep = s - p.y;
            float2 bp = p; bp.y += 2.2 - s * 0.5;
            float d = max(bar(bp, l, r, 2.6 + abs(s) * 0.5), p.y - s);
            float played = sat(0.5 - p.x * 0.35);
            float2 cu = float2(p.x * 0.16, p.y * 0.34);
            float ca = pow(1.0 - abs(sin(cu.x * 3.1 + sin(cu.y * 4.0 + uT * 1.3) * 1.2 + uT * 0.5)), 3.0) + pow(1.0 - abs(sin(cu.x * 2.3 - cu.y * 3.0 - uT * 0.9)), 4.0);
            float3 deep = mix(float3(0.05, 0.37, 0.58), float3(0.32, 0.76, 0.84), exp(-dep * 0.42));
            deep += float3(0.30, 0.45, 0.42) * ca * 0.24 * smoothstep(0.0, 1.2, dep);
            float4 wat = ink(mix(float3(0.80, 0.93, 1.0), tint(deep), played), cov(d) * mix(0.26, 0.93, played));
            float line = smoothstep(0.55, 0.0, abs(dep - 0.3)) * step(l + 1.0, p.x) * step(p.x, r - 1.0);
            wat = over(ink(float3(0.92, 1.0, 1.0), line * mix(0.45, 0.95, played)), wat);
            float4 sh = ink(float3(0.0), 0.24 * exp(-max(d, 0.0) * 0.8) * (1.0 - cov(d)));
            float lift = uTouch * 7.0, bob = surf(0.0) * 0.7 + 0.35 * sin(uT * 2.2), slope = (surf(3.0) - surf(-3.0)) / 6.0;
            float sc = uPop * (1.0 + 0.16 * uTouch);
            float2 q = p / sc - float2(0.0, 7.0 - 1.9 + bob + lift);
            float3x3 R = pose(-0.62 - (1.0 - uYaw) * 0.95, 0.20, uLean + slope * 0.6 * (1.0 - uTouch) + sin(uT * 7.0) * 0.07 * uTouch);
            float4 du = model(q, R, float3(0.5, 7.0, 0), 15.0, 0.0, float3(0.10, 0.45, 0.75));
            // the reflection breaks up in the waves
            float4 col = over(wat, sh);
            float under = smoothstep(-0.1, 0.5, dep) * (1.0 - uTouch * 0.9);
            du.rgb = mix(du.rgb, du.a * float3(0.28, 0.68, 0.78), under * 0.72);
            du *= 1.0 - under * smoothstep(1.5, 4.0, dep);
            col = over(du, col);
            col = over(ink(float3(0.95, 1.0, 1.0), smoothstep(0.6, 0.0, abs(dep - 0.25)) * smoothstep(10.5, 7.5, abs(p.x + 0.5)) * (1.0 - uTouch) * 0.9), col);
            for (int i = 0; i < 12; i++) {                     // drops thrown and dripping
                float k = float(i), ph = fract(uT * (0.9 + 0.5 * h1(k)) + h1(k + 9.0)), sp = max(uTouch * 0.9, uSpd);
                float2 o = float2((h1(k + 3.0) - 0.5) * 26.0 * (0.25 + ph), 13.0 * ph * (1.0 - ph) * (1.0 + 2.0 * h1(k + 5.0) * sp));
                float dd = length((p - o) * float2(1.0, 0.8)) - (0.75 - 0.5 * ph) * (0.6 + 0.7 * h1(k + 1.0));
                col = over(ink(mix(float3(0.45, 0.85, 1.0), float3(1.0), sat(-dd * 1.6)), cov(dd) * sp * (1.0 - ph * ph)), col);
            }
            return half4(col);
        }
        """;

    static final String CAT = """
        const float3 FUR = float3(0.085, 0.08, 0.10);
        const float3 PAPER = float3(1.0, 0.94, 0.85);
        float c2(float2 p, float2 a, float2 b, float ra, float rb) { float2 pa = p - a, ba = b - a; float h = sat(dot(pa, ba) / dot(ba, ba)); return length(pa - ba * h) - mix(ra, rb, h); }
        // One leg: planted while it carries weight, lifted and folded while it swings.
        float leg(float2 p, float2 hip, float ph, float fr) {
            float run = uSpd, st = mix(0.62, 0.45, run), s = 2.9 + 1.7 * run, m = uPlay;
            float sw = sat((ph - st) / (1.0 - st)), e = sw * sw * (3.0 - 2.0 * sw);
            float x = ph < st ? mix(s, -s, ph / st) : mix(-s, s, e), up = sin(sw * 3.1416) * (1.9 + 1.5 * run);
            float2 f = float2(hip.x + fr * 0.5 + x * m, 1.0 + up * m);
            float2 k = mix(hip, f, 0.52) + float2((1.0 - 2.0 * fr) * -0.5 + (fr * 1.6 - 0.3) * sin(sw * 3.1416) * m, 0.2);
            float d = smin(c2(p, hip, k, 2.3, 1.65), c2(p, k, f, 1.6, 1.05), 0.5);
            return smin(d, c2(p, f - float2(0.1, 0.05), f + float2(0.75, -0.1), 0.95, 0.85), 0.4);
        }
        float tail(float2 p) {
            float w = sin(uT * 2.1), hi = uTouch * (1.0 - uSpd);
            float2 a = float2(-6.6, 10.4), d = float2(-1.0, 0.0);
            float r = 1e3; float ang = 2.45 + 0.12 * w - 0.35 * hi + 0.55 * uSpd;
            for (int i = 0; i < 7; i++) {                          // a chain of links that swings from the root out
                float f = float(i);
                float2 b = a + 1.95 * float2(cos(ang), sin(ang));
                r = min(r, c2(p, a, b, 1.12 - 0.03 * f, 1.09 - 0.03 * f));
                a = b;
                ang += (f < 2.5 ? -0.36 : 0.30) * (1.0 - 0.8 * hi) * (1.0 - 0.6 * uSpd) + 0.17 * sin(uT * 2.1 - 0.8 * f - 0.6);
            }
            return r;
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr();
            // the bar: one brushed line, thin where nobody walked yet
            float wx = p.x + uWalk, rough = 0.22 * (noise(float2(wx * 0.55, 3.0)) - 0.5);
            float d0 = bar(p, l, r, 0.55), d1 = bar(p + float2(0, rough), l, 0.0, 1.0 + rough);
            float4 col = ink(float3(0.0), 0.30 * exp(-max(d0, 0.0) * 0.8));
            col = over(ink(PAPER, cov(d0) * 0.38), col);
            col = over(ink(tint(PAPER), cov(d1)), col);
            // paw prints under the line, pressed one by one and fading behind
            float gap = 7.2, ix = floor((p.x + uWalk) / gap), cx = (ix + 0.5) * gap - uWalk;
            if (cx < -7.0 && cx > l + 2.0) {
                float a = (1.0 - sat((-cx - 7.0) / 62.0)) * smoothstep(-7.0, -9.0, cx);
                float2 q = p - float2(cx, -3.7 - 1.1 * mod(ix, 2.0));
                float pd = length((q - float2(-0.3, 0)) * float2(1.05, 0.9)) - 0.72;
                float2 qa = float2(q.x, abs(q.y));
                pd = min(pd, length(qa - float2(0.85, 0.36)) - 0.33); pd = min(pd, length(qa - float2(0.38, 0.98)) - 0.31);
                col = over(ink(float3(0.0), 0.22 * a * exp(-max(pd, 0.0) * 2.0)), col);
                col = over(ink(PAPER, cov(pd) * a), col);
            }
            float hi = uTouch * (1.0 - uSpd), sc = uPop * (1.0 + 0.12 * uTouch);
            float2 q = (p - float2(0.0, 0.5)) / sc;
            float yw = abs(uYaw) < 0.12 ? 0.12 : abs(uYaw);
            q.x = q.x / yw * (uYaw < 0.0 ? -1.0 : 1.0) + 1.2;
            if (q.x > -26.0 && q.x < 17.0) {
                float cyc = uStep / mix(10.5, 17.0, uSpd), bob = 0.32 * sin(cyc * 12.566) * uPlay * (1.0 + uSpd);
                float2 b = rot(q - float2(0, 8.4), -uLean * 0.5) + float2(0, 8.4); b.y -= bob;
                float ar = 2.8 * hi * exp(-(b.x + 1.0) * (b.x + 1.0) / 16.0);                 // back up when you touch it
                float nh = leg(q, float2(-4.6, 7.4), fract(cyc), 0.0), nf = leg(q, float2(4.4, 7.4), fract(cyc + mix(0.25, 0.40, uSpd)), 1.0);
                float fh = leg(q, float2(-3.9, 7.4), fract(cyc + mix(0.5, 0.12, uSpd)), 0.0), ff = leg(q, float2(5.1, 7.4), fract(cyc + mix(0.75, 0.52, uSpd)), 1.0);
                float body = c2(b - float2(0, ar), float2(-4.4, 8.5), float2(4.6, 8.7), 3.75, 3.55);
                body = max(body, b.y - 12.0 - ar - 0.02 * (b.x + 0.5) * (b.x + 0.5));
                float2 hp = b - float2(7.6 + 0.8 * uSpd, 14.0 - 2.0 * uSpd - 0.6 * hi + 0.25 * sin(cyc * 12.566 + 1.2) * uPlay);
                hp = rot(hp, -0.10 - 0.18 * hi + 0.25 * uSpd);
                body = smin(body, c2(b, float2(4.6, 9.2), float2(7.2 + 0.8 * uSpd, 13.0 - 2.0 * uSpd), 3.3, 2.5), 1.6);
                float head = smin(length(hp * float2(0.95, 1.0)) - 3.25, c2(hp, float2(1.0, -0.5), float2(3.6, -0.75), 2.0, 0.85), 1.1);
                float er = 0.5 * hi + 0.35 * uSpd;
                float e1 = max(c2(hp, float2(0.75, 2.0), float2(0.7 - er * 1.6, 5.4 - er), 1.65, 0.12), -5.0), e2 = c2(hp, float2(-1.7, 1.9), float2(-2.3 - er * 1.8, 5.1 - er * 1.3), 1.6, 0.12);
                head = smin(head, min(e1, e2), 0.25);
                body = smin(body, head, 0.7);
                body = min(smin(body, tail(b), 1.1), 1e3);
                float far = min(fh, ff), near = min(nh, nf);
                float al = min(min(body, far), near);
                float2 g = float2(q.x, q.y + 0.6) * float2(0.10, 0.9);
                col = over(ink(float3(0.0), 0.35 * exp(-dot(g, g))), col);
                col = over(ink(PAPER, cov((al - 0.45) * sc)), col);                             // cut-out paper edge, so it reads on dark reels
                float3 fur = FUR + float3(0.05, 0.045, 0.06) * smoothstep(7.0, 16.0, q.y);
                col = over(ink(fur, cov(al * sc)), col);
                float below = smoothstep(8.2, 6.4, q.y);
                float ln = max(smoothstep(0.24, 0.10, abs(near - 0.12)) * step(min(body, far), 0.0) * below, smoothstep(0.24, 0.10, abs(body - 0.05)) * step(far, 0.0) * step(0.15, near));
                col = over(ink(PAPER, ln * 0.85), col);
                float eo = mix(0.52, 0.10, uBlink) * (1.0 + 0.45 * hi);
                float ey = length((hp - float2(1.75, 0.45)) / float2(0.50 + 0.12 * hi, eo)) - 1.0;
                col = over(ink(PAPER, cov(ey * 0.5)), col);
                col = over(ink(FUR, cov(length(hp - float2(1.9, 0.42)) - 0.20) * step(ey, 0.0)), col);
                float ns = length((hp - float2(4.35, -0.45)) / float2(0.42, 0.34)) - 1.0;
                col = over(ink(float3(0.93, 0.62, 0.55), cov(ns * 0.4)), col);
                float wk = min(min(c2(hp, float2(2.0, -1.2), float2(0.3, -0.85), 0.09, 0.05), c2(hp, float2(2.05, -1.55), float2(0.5, -1.65), 0.09, 0.05)), c2(hp, float2(2.2, -1.85), float2(0.95, -2.3), 0.09, 0.05));
                col = over(ink(PAPER, cov(wk) * 0.75), col);
            }
            return half4(col);
        }
        """;

    static final String ANIME = """
        float star2(float2 p, float r, float rf) {
            const float2 k1 = float2(0.809016994, -0.587785252); const float2 k2 = float2(-0.809016994, -0.587785252);
            p.x = abs(p.x); p -= 2.0 * max(dot(k1, p), 0.0) * k1; p -= 2.0 * max(dot(k2, p), 0.0) * k2;
            p.x = abs(p.x); p.y -= r;
            float2 ba = rf * float2(-k1.y, k1.x) - float2(0, 1); float h = clamp(dot(p, ba) / dot(ba, ba), 0.0, r);
            return length(p - ba * h) * sign(p.y * ba.x - p.x * ba.y);
        }
        float petal(float2 q, float s) {
            q /= s; q.x = abs(q.x);
            float d = length(q + float2(0.75, 0.0)) - 1.75;
            return smax(d, -(length(q - float2(0.0, 1.95)) - 0.75), 0.25) * s;
        }
        const float3 INK = float3(0.11, 0.09, 0.12);
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), e = max(uTouch * 0.7, uSpd);
            float fr = floor(uT * 12.0), T = fr / 12.0, bo = floor(uT * 8.0);      // drawn on twos; the line boils
            float2 wb = 0.34 * float2(noise(p * 0.35 + bo * 3.7) - 0.5, noise(p * 0.35 + bo * 5.1 + 9.0) - 0.5) * 2.0;
            float2 b = p + wb;
            float wx = p.x + uWalk;                                // the stroke stays on the paper
            float4 col = float4(0.0);
            float rl = abs(b.y + 0.25 * sin(wx * 0.05)) - 0.42 * (0.75 + 0.5 * noise(float2(wx * 0.2, 2.0)));
            float inb = smoothstep(l - 0.5, l + 0.5, p.x) * smoothstep(r + 0.5, r - 0.5, p.x);
            col = ink(float3(0.0), 0.24 * inb * exp(-abs(p.y) * 0.6));
            col = over(ink(float3(1.0, 0.97, 0.91), cov(rl) * inb * 0.55), col);
            // vermilion, loaded brush at the head, dry bristles at the start
            float dry = sat((p.x - l) / max(-l, 1.0)), wd = 1.7 + 1.3 * noise(float2(wx * 0.07, 5.0)) + 1.6 * exp(min(p.x, 0.0) * 0.05) * (0.4 + e);
            float br = noise(float2(wx * 0.10, p.y * 2.6 + 40.0)), bd = abs(b.y - 0.5 * sin(wx * 0.06)) - wd;
            float pt = cov(bd + 0.9 * (br - 0.5)) * smoothstep(0.62 + 0.5 * dry, 0.55 + 0.5 * dry, br) * smoothstep(l - 0.5, l + 2.0, p.x + 2.0 * br) * step(p.x, 1.0);
            col = over(ink(float3(0.0), 0.20 * smoothstep(2.5, -0.5, bd) * step(l, p.x) * step(p.x, 0.0)), col);
            col = over(ink(tint(mix(float3(0.88, 0.25, 0.17), float3(0.72, 0.16, 0.13), step(b.y, -wd * 0.35))), pt), col);
            // speed lines: ink, tapered at both ends, only when there is speed
            for (int i = 0; i < 8; i++) {
                float f = float(i), k = h1(f * 3.1 + fr), len = (10.0 + 16.0 * h1(f + fr * 1.7)) * (0.4 + e);
                float2 q = p - float2(-12.0 - 26.0 * k, (h1(f * 1.9 + fr * 0.7) - 0.5) * 24.0 + 1.0);
                float tp = sat(1.0 - abs(q.x) / len), ln = abs(q.y) - 0.62 * tp;
                float on = step(0.12, e) * step(f, 1.0 + 8.0 * e) * step(abs(q.x), len) * step(l - 4.0, p.x);
                col = over(ink(float3(1.0, 0.97, 0.91), cov(ln - 0.32) * on), col);
                col = over(ink(INK, cov(ln) * on), col);
            }
            // cherry petals, two flat tones and a line
            for (int i = 0; i < 6; i++) {
                float f = float(i), ph = fract(T * (0.12 + 0.07 * h1(f + 21.0)) + h1(f)), s = 0.95 + 0.7 * h1(f + 30.0);
                float2 o = float2(8.0 - ph * 78.0 + 3.0 * sin(T * 1.3 + f), 17.0 - ph * 20.0 + 2.2 * sin(T * 1.9 + f * 2.0));
                float2 q = rot(p - o, T * (1.0 + h1(f + 3.0)) + f); q.x /= 0.32 + 0.68 * abs(cos(T * 2.1 + f * 1.7));
                float dd = petal(q, s), a = step(0.06, ph) * step(ph, 0.92 - 0.1 * h1(f)) * step(l, o.x);
                col = over(ink(INK, cov(dd - 0.42) * a), col);
                col = over(ink(q.x > 0.15 ? float3(0.96, 0.66, 0.68) : float3(1.0, 0.87, 0.85), cov(dd) * a), col);
            }
            // the star: smear when fast, two-tone, one hard highlight, heavy line
            float sc = uPop * (1.0 + 0.24 * uTouch), sm = 1.0 + 0.45 * uSpd, an = T * 1.1 + uWalk * 0.045;
            float2 q = rot(b, -uLean) / (sc * float2(sm, 1.0 / sqrt(sm))); q = rot(q, an);
            float d = star2(q, 8.4, 0.50) * sc - 0.9;
            col = over(ink(INK, cov(d - 1.0)), col);
            float2 lq = rot(q, -an);                              // light stays put while it spins
            float fa = atan(q.x, q.y), fc2 = fract(fa / 1.2566 + 0.5) - 0.5;                    // facets
            float3 yl = float3(0.99, 0.80, 0.25);
            float shd = step(0.0, fc2 * 1.4 + (-lq.y * 0.055 + lq.x * 0.03));
            yl = mix(yl, float3(0.93, 0.55, 0.16), shd);
            yl = mix(yl, float3(1.0, 0.95, 0.76), step(length(lq - float2(-2.0, 2.9)) + 0.5 * abs(lq.x + 2.0), 1.7));
            col = over(ink(yl, cov(d)), col);
            float ex = 1.0 - max(uBlink, 0.0); float2 fq = rot(b, -uLean) / sc - float2(0.9, 0.2);     // a determined little face
            float ey = length((float2(abs(fq.x) - 1.9, fq.y)) / float2(0.75, mix(0.2, 1.45, ex))) - 1.0;
            float brw = abs(fq.y - 2.5 - (0.25 + 0.35 * uTouch) * (abs(fq.x) - 1.9)) - 0.33; brw = max(brw, abs(abs(fq.x) - 1.9) - 1.2);
            float mt = uTouch > 0.4 ? max(length(fq - float2(0, -1.9)) - 1.25, fq.y + 1.9) : max(abs(length(fq - float2(0, -1.5)) - 0.9) - 0.26, fq.y + 1.6);
            col = over(ink(INK, max(cov(ey), max(cov(brw) * uTouch, cov(mt))) * cov(d)), col);
            return half4(col);
        }
        """;

    static final String SNAIL = """
        // Seen from above, like a little toy pushed along its groove.
        float4 gloss(float2 n2, float3 lo, float3 hi) {
            float3 n = float3(n2, sqrt(max(0.0, 1.0 - dot(n2, n2))));
            float k = dot(n, normalize(float3(-0.30, 0.75, 0.62)));
            float3 c = mix(lo, hi, smoothstep(-0.25, 0.95, k));
            c += 0.75 * pow(sat(dot(n, normalize(float3(-0.22, 0.52, 0.95)))), 38.0);
            c += lo * 0.8 * sq(sat(-n.y)) * sat(1.0 - n.z);          // light coming back from the groove
            return float4(c, 1.0);
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr();
            // the groove, cut into the picture: dark lip above, light lip below
            float w = 2.0, d = bar(p, l - 1.0, r + 1.0, w), up = bar(p + float2(0, 0.75), l - 1.0, r + 1.0, w);
            float4 col = ink(float3(0.0), 0.22 * exp(-max(d, 0.0) * 0.7));
            col = over(ink(float3(1.0), 0.55 * cov(bar(p + float2(0, 0.35), l - 1.0, r + 1.0, w)) * (1.0 - cov(d))), col);
            col = over(ink(float3(0.84, 0.89, 0.90) * (1.0 - 0.34 * smoothstep(-0.9, 0.5, up)), cov(d) * 0.92), col);
            // what it leaves behind: a bead of green gel lying in the groove
            float wx = p.x + uWalk, th = 1.35 + 0.22 * sin(wx * 0.55) + 0.18 * sin(wx * 0.23 + 1.0), g = bar(p, l, -2.0, th);
            float ny = clamp(p.y / th, -1.0, 1.0);
            float3 gel = mix(tint(float3(0.09, 0.50, 0.10)), tint(float3(0.45, 0.88, 0.22)), smoothstep(-1.0, 0.7, ny));
            gel += 0.55 * smoothstep(0.24, 0.0, abs(ny - 0.52)) * smoothstep(0.2, 0.9, noise(float2(wx * 0.22, 4.0)) + 0.25);
            col = over(ink(float3(0.0), 0.25 * exp(-max(g, 0.0) * 1.6) * cov(d)), col);
            col = over(ink(gel, cov(g)), col);

            float ex = 1.0 - 0.80 * smoothstep(0.35, 0.95, uSpd), wave = sin(uStep * 0.75) * uPlay;
            float sc = uPop * (1.0 + 0.14 * uTouch), al = (1.0 - uYaw) * 1.5708;
            float2 c = p - float2(-1.0, 0.0);
            float lift = 1.0 + uTouch;
            float2 sq2 = (c - float2(0.4, -2.6 * lift)) / float2(8.2, 7.4);
            float4 shd = ink(float3(0.10, 0.03, 0.0), 0.50 * exp(-pow(dot(sq2, sq2) + 0.02, 1.4) * 1.8));
            col = over(shd, col);
            float2 q = rot(c / sc, -al);
            q = rot(q, -0.10 * sin(uStep * 0.375) * uPlay);
            // body: tail behind, neck and head in front
            float tl = -8.0 - 6.6 * ex - 0.9 * wave * ex, hd = 6.0 + 4.6 * ex + 0.7 * wave * ex;
            float bx = clamp(q.x, tl, hd), k = q.x < 0.0 ? sat((bx - tl) / (-tl)) : 1.0 - 0.10 * sat(bx / hd);
            float rad = q.x < 0.0 ? mix(0.9, 3.7, pow(k, 0.75)) : mix(2.3, 2.75, sat((bx - hd + 5.0) / 5.0)), rp = 0.10 * sin(q.x * 2.6 + uStep * 0.75 * 2.0);
            float bd = length(q - float2(bx, 0)) - rad - rp;
            float2 bn = rot((q - float2(bx, 0)) / (rad + 0.05), al);
            float3 green = gloss(clamp(bn, -0.99, 0.99) * 0.97, float3(0.05, 0.42, 0.07), float3(0.45, 0.90, 0.20)).rgb;
            green = mix(green, green * 0.72, 0.5 * smoothstep(0.3, 1.0, sin(q.x * 2.6 + uStep * 1.5)) * step(q.x, 0.0));
            // feelers
            float2 h = float2(hd + 1.4, 0), a2 = float2(q.x, abs(q.y)); float sd = q.y < 0.0 ? -1.0 : 1.0;
            float fl = (0.25 + 0.75 * ex) * (1.0 - 0.25 * uTouch), wg = 0.16 * sin(uT * 2.3 + sd * 1.1) + 0.35 * uTouch;
            float2 dir = rot(float2(4.1, 4.6) * fl, wg), tip = h + dir, md = h + dir * 0.55 + float2(0.5, -0.4) * fl;
            float2 r0 = a2 - h - float2(0, 0.9), s0 = md - h - float2(0, 0.9); float f1 = length(r0 - s0 * sat(dot(r0, s0) / dot(s0, s0))) - 0.36;
            float2 r1 = a2 - md, s1 = tip - md; f1 = min(f1, length(r1 - s1 * sat(dot(r1, s1) / dot(s1, s1))) - 0.33);
            float kn = length(a2 - tip) - 0.95;
            col = over(ink(float3(0.02, 0.18, 0.05), cov((min(f1, kn) - 0.22) * sc) * 0.55), col);
            col = over(ink(float3(0.10, 0.68, 0.28), cov(f1 * sc)), col);
            col = over(ink(mix(float3(0.10, 0.68, 0.28), float3(0.80, 1.0, 0.72), cov(length(a2 - tip - float2(-0.15, 0.2)) - 0.45)), cov(kn * sc)), col);
            col = over(ink(float3(0.02, 0.18, 0.05), cov((bd - 0.25) * sc) * 0.6), col);
            col = over(ink(green, cov(bd * sc)), col);
            // the shell: a dome with two ribs winding into the middle
            float R = 7.2 + 0.12 * wave, rr = length(q), sa = atan(q.y, q.x) + al, t = pow(rr / R, 0.72) * 2.35;
            float tw = fract(t * 1.0 - sa / 6.2832 * 1.0), tw2 = fract(tw * 2.0);
            float rib = tw2 * (1.0 - tw2) * 4.0, slope = (0.5 - tw2) * 1.1;
            float2 rn = rot(q / max(rr, 0.001), al);
            float2 sn = rn * (sat(rr / R) * 0.80 + slope * 0.62 * smoothstep(0.0, 1.2, rr));
            float sdw = rr - R;
            float3 sh = gloss(clamp(sn, -0.98, 0.98), float3(0.70, 0.40, 0.26), float3(1.0, 0.90, 0.78)).rgb;
            sh = mix(sh, sh * float3(1.0, 0.84, 0.72), step(0.5, tw) * 0.55);
            sh *= mix(0.62, 1.0, smoothstep(0.0, 0.42, rib));
            sh *= 1.0 - 0.30 * smoothstep(-1.6, 0.0, sdw);
            col = over(ink(float3(0.0), 0.34 * exp(-max(sdw, 0.0) * 1.1) * step(0.0, sdw) * cov(bd)), col);
            col = over(ink(float3(0.36, 0.18, 0.10), cov((sdw - 0.22) * sc)), col);
            col = over(ink(sh, cov(sdw * sc)), col);
            return half4(col);
        }
        """;

    static final String CUTE = """
        float map(float3 p, float id) {
            float az = abs(p.z), ax = abs(p.x), wob = 0.10 * sin(uT * 6.0 + p.y) * uTouch;
            float b = ell(p - float3(0, 7.0, 0), float3(8.6 + wob, 7.1, 7.6));
            b = smax(b, -(p.y - 0.4), 1.6);
            float3 q = float3(ax, p.y, p.z);
            float tw = 0.35 * sin(uT * 3.1) * uPlay;
            b = smin(b, cap(q, float3(4.2, 12.0, 0), float3(5.7 + tw, 16.4, -0.3), 2.1, 1.35), 1.7);           // ears
            b = smin(b, ell(q - float3(7.6, 5.6 + 2.6 * uTouch, 2.2), float3(1.9, 1.5, 1.4)), 0.8);            // arms
            b = smin(b, ell(q - float3(3.4, 0.9, 2.6), float3(2.2, 1.1, 2.4)), 0.7);                            // feet
            return b;
        }
        float4 mat(float3 p, float id) {
            float ax = abs(p.x); float3 c = mix(float3(0.98, 0.84, 0.80), float3(1.0, 0.97, 0.93), smoothstep(1.0, 11.0, p.y)); float gl = 0.12;
            if (p.z > 0.0) {
                float2 e = float2(ax - 3.15, p.y - 7.7);
                float open = 1.0 - max(uBlink, smoothstep(0.55, 0.8, uTouch));
                float ed = length(e / float2(1.0, max(open, 0.05) * 1.35)) - 1.0;
                if (open > 0.5) {
                    if (ed < 0.0) { c = float3(0.17, 0.09, 0.15); gl = 1.0; c = mix(c, float3(1.0), smoothstep(0.46, 0.34, length(float2(p.x - sign(p.x) * 3.15 + 0.32, e.y - 0.45)))); c = mix(c, float3(0.75, 0.55, 0.75), smoothstep(0.3, 0.2, length(float2(p.x - sign(p.x) * 3.15 - 0.3, e.y + 0.55)))); }
                } else {                                         // happy eyes
                    float ar = abs(length(e - float2(0, -0.75)) - 1.15) - 0.30; ar = max(ar, -(e.y + 0.45));
                    c = mix(c, float3(0.17, 0.09, 0.15), smoothstep(0.12, 0.0, ar));
                }
                float2 m = float2(p.x, p.y - 6.3);
                float sm = abs(length(float2(abs(m.x) - 0.62, m.y)) - 0.62) - 0.22; sm = max(sm, m.y);
                float mo = max(length(m / float2(1.25, 1.75)) - 1.0, m.y);
                c = mix(c, float3(0.17, 0.09, 0.15), smoothstep(0.12, 0.0, sm) * (1.0 - smoothstep(0.4, 0.6, uTouch)));
                if (uTouch > 0.5 && mo < 0.0) c = mix(float3(0.62, 0.14, 0.26), float3(1.0, 0.50, 0.56), smoothstep(-0.7, -1.1, m.y));
                c = mix(c, float3(0.98, 0.50, 0.46), 0.72 * smoothstep(1.7, 0.5, length((float2(ax - 5.3, p.y - 5.9)) * float2(0.85, 1.25))));
            }
            c = mix(c, float3(0.98, 0.66, 0.62), smoothstep(1.35, 0.5, length(float2(ax - 5.0, (p.y - 14.2) * 0.55))) * step(0.3, p.z) * step(12.4, p.y));
            return float4(c, gl);
        }
        //@studio
        float heart2(float2 p) {
            p.x = abs(p.x); p.y += 0.5;
            if (p.y + p.x > 1.0) return length(p - float2(0.25, 0.75)) - 0.3536;
            float2 a = p - float2(0, 1); float m = max(p.x + p.y, 0.0) * 0.5; float2 b = p - m;
            return sqrt(min(dot(a, a), dot(b, b))) * sign(p.x - p.y);
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), k = sat((p.x - l) / max(-l, 1.0));
            float4 col = rail(p, 1.5);
            // strawberry milk in a straw
            float d = bar(p, l, 0.0, 1.9), v = p.y / 1.9;
            float3 cd = tint(float3(0.98, 0.62, 0.62)) * (0.92 + 0.12 * v); cd += 0.25 * smoothstep(0.26, 0.0, abs(v - 0.46));
            col = over(ink(cd, cov(d)), col);
            // one hop: gather, stretch, float, land, settle
            float c = fract(uT * 1.15 + uHold * 0.3), air = sat((c - 0.16) / 0.62), h = 4.0 * air * (1.0 - air);
            float amp = mix(0.0, 5.0, uPlay) + 4.5 * uTouch, land = c > 0.78 ? exp(-(c - 0.78) * 16.0) * cos((c - 0.78) * 42.0) : 0.0;
            float ant = c < 0.16 ? sin(c / 0.16 * 3.1416) : 0.0;
            float sy = 1.0 + (0.17 * (1.0 - 2.0 * abs(air - 0.5)) * step(0.001, h) * abs(1.0 - 2.0 * air) * 2.0 - 0.20 * land - 0.13 * ant) * sat(amp * 0.25) + 0.015 * sin(uT * 2.4);
            float y = h * amp, sw = 1.0 / (1.0 + y * 0.12);
            col = over(ink(float3(0.25, 0.0, 0.12), 0.45 * sw * exp(-dot((p - float2(0, 1.2)) * float2(0.13 / sw, 0.8), (p - float2(0, 1.2)) * float2(0.13 / sw, 0.8)))), col);
            for (int i = 0; i < 7; i++) {
                float f = float(i), ph = fract(uT * (0.28 + 0.16 * h1(f)) + h1(f + 2.0)), s = (1.7 + 1.7 * h1(f + 6.0)) * smoothstep(0.0, 0.2, ph);
                float2 q = p - float2(-5.0 - 26.0 * h1(f + 4.0) + 2.4 * sin(uT * 1.8 + f * 2.0), 3.0 + ph * 19.0);
                q = rot(q, 0.35 * sin(uT * 2.0 + f)); float hd = heart2(q / s) * s;
                float3 hc = float3(0.94, 0.33, 0.36) * (0.92 + 0.12 * q.y / s);
                if (q.x + p.x > l * 2.0) col = over(ink(hc, cov(hd) * smoothstep(1.0, 0.65, ph) * uTouch), col);
            }
            float2 q = p - float2(0, 1.4 + y); q = rot(q, -uLean); q /= float2(1.0 / sqrt(sy), sy) * uPop * (1.0 + 0.10 * uTouch);
            float yw = 0.42 * uYaw + 0.10 * sin(uT * 1.1);
            col = over(model(q - float2(0, 8.4), pose(yw, 0.10, 0.0), float3(0, 8.4, 0), 12.6, 0.0, float3(0.75, 0.42, 0.40)), col);
            return half4(col);
        }
        """;

    static final String GLASS = """
        // The bar itself as a function, so the droplet can really bend it.
        float4 under(float2 p) {
            float l = xl(), r = xr(), w = 2.0 + 0.5 * uTouch;
            float d = bar(p, l, r, w), v = p.y / w;
            float4 c = ink(float3(0.0), 0.25 * exp(-max(d, 0.0) * 0.8));
            float edge = smoothstep(0.55, 0.0, abs(d + 0.25));
            c = over(ink(float3(1.0), cov(d) * (0.20 + 0.10 * v + 0.35 * edge * sat(0.4 + 0.6 * v))), c);
            float f = bar(p, l, 0.0, w);
            float3 fl = tint(float3(0.97, 0.98, 1.0)) * (0.93 + 0.07 * v);
            return over(ink(fl, cov(f)), c);
        }
        float shape(float2 p) {                                  // two drops pulled apart by speed, joined by surface tension
            float s = uSpd * 15.0 * uYaw, r = (5.9 + 2.0 * uTouch) * uPop, sq = 1.0 - 0.16 * uSpd;
            float2 q = p / float2(1.42 + 0.12 * uTouch + 0.14 * uSpd, sq);
            float wob = 0.16 * sin(atan(q.y, q.x) * 3.0 + uT * 2.6) * (0.35 + uTouch);
            float a = length(q) - r - wob;
            float b = length((p + float2(s, 0)) / float2(1.0, 0.9)) - r * (0.86 - 0.36 * uSpd);
            float c = length(p + float2(s * 1.75, 0)) - r * 0.30 * smoothstep(0.1, 0.5, uSpd);
            float two = smin(a, b, 6.0);
            return smin(two, c, 5.0);
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float d = shape(p);
            float4 col = under(p);
            float sh = shape(p + float2(-0.4, 2.6));
            col = over(ink(float3(0.0, 0.03, 0.10), 0.34 * smoothstep(5.0, -4.0, sh) * (1.0 - cov(d))), col);
            // light focused by the drop, under it
            col = over(light(float3(0.85, 0.93, 1.0) * 0.35 * exp(-sq(length((p + float2(0, 9.5 + uTouch * 2.0)) * float2(0.20, 0.55)))) * (0.6 + 0.6 * uTouch)), col);
            if (d < 1.0) {
                float2 e = float2(0.25, 0);
                float2 g = normalize(float2(shape(p + e.xy) - shape(p - e.xy), shape(p + e.yx) - shape(p - e.yx)) + 1e-5);
                float dep = 5.2, z = sat(-d / dep), tilt = sqrt(1.0 - z * z) * (1.0 - z);     // lens profile: flat middle, steep rim
                tilt = pow(1.0 - z, 2.2);
                float2 bend = g * tilt * 7.5;
                float2 mg = p * 0.80;                                                           // it magnifies what is behind it
                float4 cr = under(mg - bend * 0.93), cg = under(mg - bend), cb = under(mg - bend * 1.07);
                float4 gl = float4(cr.r, cg.g, cb.b, max(cg.a, max(cr.a, cb.a)));
                float3 n = normalize(float3(g * tilt * 1.6, 0.55 + z));
                float fres = pow(1.0 - n.z, 1.6);
                float4 body = over(gl, ink(float3(0.82, 0.92, 1.0), 0.13 + 0.12 * sat(-p.y * 0.12 + 0.3)));
                float up = sat(dot(g, normalize(float2(-0.45, 0.9)))), dn = sat(dot(g, normalize(float2(0.45, -0.9))));
                float rim = smoothstep(1.15, 0.0, abs(d + 0.55));
                float3 hi = float3(1.0) * rim * (pow(up, 1.6) * 1.5 + pow(dn, 2.2) * 1.0 + 0.14);
                float an = atan(g.y, g.x);
                hi += (0.5 + 0.5 * cos(an * 2.0 + float3(0.0, 2.1, 4.2) + uLean * 3.0)) * smoothstep(1.5, 0.0, abs(d + 1.0)) * 0.10;   // dispersion
                float2 sp = p - float2(-2.1, 3.4) * (1.0 + 0.25 * uTouch) - float2(uLean * 6.0, 0.0);
                hi += 0.95 * smoothstep(1.0, 0.35, length(rot(sp, -0.5) * float2(0.42, 1.25)));
                hi += fres * float3(0.45, 0.62, 0.85) * 0.35;
                body = over(light(hi * 1.5), body);
                col = over(body * cov(d), col);
            }
            return half4(col);
        }
        """;

    static final String ARCADE = """
        float jaw() { float o = abs(sin((uWalk / 9.0) * 3.1416 + uHold * 7.0)); return 0.06 + 0.56 * mix(0.35 + 0.1 * sin(uT * 2.0), o, max(uPlay, uTouch)); }
        float map(float3 p, float id) {
            if (id < 0.5) {
                float b = length(p) - 8.0;
                float a = jaw(), w = max(dot(p.xy - float2(-1.4, 0), float2(-sin(a), cos(a))), -dot(p.xy - float2(-1.4, 0), float2(sin(a), cos(a))));
                b = smax(b, -w, 0.9);
                float3 e = float3(p.x - 2.0, p.y - 5.0, abs(p.z) - 4.2);
                b = min(b, length(e) - 1.75);
                float an = 0.25 * sin(uT * 5.0) * uPlay - uLean;       // an antenna that lags behind
                b = smin(b, cap(p, float3(-1.8, 7.2, 0), float3(-3.0 - an * 3.0, 10.6, 0), 0.75, 0.4), 0.8);
                b = min(b, length(p - float3(-3.2 - an * 3.4, 11.6, 0)) - 1.35);
                return b;
            }
            float2 q = p.xz; float r = length(q);
            float hem = -5.0 + 0.9 * sin(atan(q.y, q.x) * 6.0 + uT * 6.0);
            float b = p.y > 0.5 ? length(p - float3(0, 0.5, 0)) - 6.0 : r - 6.0 - 0.02 * (p.y - 0.5) * (p.y - 0.5);
            b = smax(b, hem - p.y, 0.7);
            b = smax(b, -(length(float3(p.x, p.y + 6.0, p.z)) - 4.2), 0.6);
            b = min(b, ell(float3(p.x - 4.3, p.y - 1.4, abs(p.z) - 2.3), float3(1.5, 2.0, 1.55)));
            return b * 0.8;
        }
        float4 mat(float3 p, float id) {
            if (id < 0.5) {
                float3 e = float3(p.x - 2.0, p.y - 5.0, abs(p.z) - 4.2);
                if (length(e) < 1.9) return float4(mix(float3(0.08, 0.07, 0.12), float3(1.0), uBlink > 0.5 ? 0.0 : smoothstep(0.62, 0.46, length(e.xy - float2(0.5, 0.75)))), 1.0);
                if (length(p) < 7.55) return float4(mix(float3(0.40, 0.05, 0.20), float3(0.98, 0.34, 0.44), sat(p.x * 0.12)), 0.3);
                if (p.y > 9.7) return float4(0.95, 0.40, 0.31, 0.6);
                float3 bc = mix(float3(0.16, 0.56, 0.52), float3(0.50, 0.84, 0.70), sat(0.5 + p.y * 0.075));
                bc = mix(bc, float3(1.0, 0.50, 0.62), 0.6 * smoothstep(1.7, 0.7, length(float3(p.x - 3.2, p.y - 2.3, abs(p.z) - 6.3))));
                return float4(bc, 0.45);
            }
            float3 e = float3(p.x - 4.3, p.y - 1.4, abs(p.z) - 2.3);
            if (length(e / float3(1.5, 2.0, 1.55)) < 1.12) return float4(mix(float3(1.0), float3(0.10, 0.12, 0.45), smoothstep(1.0, 0.85, length(float2(e.y + 0.1, e.z - 0.2)))), 1.0);
            float3 c = mix(float3(0.98, 0.90, 0.78), float3(0.56, 0.70, 0.86), uTouch);
            return float4(c, 0.35);
        }
        //@studio
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr();
            float4 col = float4(0.0);
            float d = bar(p, l, r, 3.4);                          // a groove in painted wood
            float in1 = sat(-d / 1.4), pl = smoothstep(0.4, -0.4, p.x);
            col = ink(float3(0.0), 0.28 * exp(-max(d, 0.0) * 0.8));
            float3 gv = mix(float3(0.13, 0.15, 0.27), tint(float3(0.93, 0.42, 0.33)), pl);
            gv *= 1.0 - 0.38 * (1.0 - in1) * sat(0.5 + p.y * 0.25); gv += 0.10 * (1.0 - in1) * sat(-p.y * 0.3);
            col = over(ink(gv, cov(d) * mix(0.80, 0.97, pl)), col);
            col = over(ink(float3(1.0, 0.95, 0.86), cov(abs(d) - 0.32) * 0.95), col);
            float gp = 9.0, ix = floor((p.x + uWalk) / gp), cx = (ix + 0.5) * gp - uWalk;      // dots stay put on the bar
            if (cx > 5.0 && cx < r - 2.0) {
                float big = step(mod(ix, 6.0), 0.5), rr = 1.05 + big * (0.95 + 0.25 * sin(uT * 6.0)); float2 q = p - float2(cx, 0); float dd = length(q) - rr;
                float3 dc = mix(float3(1.0, 0.93, 0.80), float3(0.98, 0.76, 0.28), big);
                col = over(ink(dc * (0.86 + 0.16 * q.y / rr), cov(dd)), col);
            }
            for (int i = 0; i < 8; i++) {                         // square sparks from the last bite
                float f = float(i), ph = fract(uWalk / gp + 0.15), a = (h1(f + 2.0) - 0.5) * 3.4, sp = 7.0 + 11.0 * h1(f);
                float2 q = p - float2(7.0 - sp * ph * 0.5, 0) - float2(cos(a), sin(a) * 1.2) * sp * ph * 0.8; q = abs(rot(q, ph * 5.0 + f)); float sq = max(q.x, q.y) - 0.62 * (1.0 - ph);
                col = over(ink(h1(f + 8.0) > 0.5 ? float3(0.98, 0.76, 0.28) : float3(1.0, 0.93, 0.80), cov(sq) * (1.0 - ph) * max(uPlay, uTouch)), col);
            }
            float gx = -23.0 + 5.0 * uTouch * (1.0 - uSpd) - 7.0 * uSpd + 1.2 * sin(uT * 1.7);
            float gin = smoothstep(l + 2.0, l + 12.0, gx);
            col = over(ink(float3(0.0), 0.3 * gin * exp(-dot((p - float2(gx, -4.0)) * float2(0.16, 0.6), (p - float2(gx, -4.0)) * float2(0.16, 0.6)))), col);
            if (gin > 0.0) col = over(model((p - float2(gx, 2.0 + 1.0 * sin(uT * 3.2))) / (0.92 * uPop), pose(-0.72 - (1.0 - uYaw) * 0.85, 0.12, uLean * 1.2 + 0.05 * sin(uT * 3.2)), float3(0), 9.0, 1.0, float3(0.6, 0.35, 0.3)) * gin, col);
            col = over(ink(float3(0.0), 0.34 * exp(-dot((p - float2(0, -5.5)) * float2(0.13, 0.6), (p - float2(0, -5.5)) * float2(0.13, 0.6)))), col);
            col = over(model((p - float2(0, 3.4 + 0.5 * abs(sin(uWalk / 9.0 * 3.1416)))) / (uPop * (0.95 + 0.17 * uTouch)), pose(-0.55 - (1.0 - uYaw) * 1.02, 0.14, uLean), float3(0, 1.8, 0), 12.0, 0.0, float3(0.6, 0.35, 0.3)), col);
            return half4(col);
        }
        """;

    static final String ROCKET = """
        float map(float3 p, float id) {
            float r = length(p.yz), x = p.x;
            float w = 4.1 * sqrt(sat((11.5 - x) / 14.0)) * smoothstep(-26.0, -1.0, x);
            float b = max((r - w) * 0.72, -(x + 7.6));
            b = smax(b, x - 11.4, 0.6);
            b = min(b, max(r - 2.3 + 0.35 * (x + 8.2), abs(x + 8.2) - 1.3) - 0.15);                              // nozzle
            float a = atan(p.z, p.y) , s = 2.0944; a = mod(a + s * 0.5, s) - s * 0.5;
            float2 q = float2(cos(a), sin(a)) * r;
            float f = max(abs(q.y) - 0.42, max(q.x - 7.6 - 0.45 * min(x + 5.5, 0.0), max(x + 1.2 + (q.x - 3.0) * 0.85, -(x + 10.6 - 0.12 * q.x))));
            b = smin(b, f - 0.25, 0.7);
            float3 wn = float3(x - 2.6, p.y - 0.0, abs(p.z) - 3.35);
            float rg = length(wn.xy) ;
            b = min(b, length(float2(rg - 1.75, wn.z)) - 0.45);
            b = min(b, ell(wn, float3(1.6, 1.6, 0.55)));
            return b * 0.8;
        }
        float4 mat(float3 p, float id) {
            float r = length(p.yz);
            float3 wn = float3(p.x - 2.6, p.y, abs(p.z) - 3.35); float rg = length(wn.xy);
            if (rg < 1.4 && wn.z > -0.6) return float4(mix(float3(0.10, 0.30, 0.75), float3(0.45, 0.85, 1.0), sat(0.5 + p.y * 0.4)), 1.0);
            if (rg < 2.3 && wn.z > -0.5) return float4(0.95, 0.72, 0.30, 1.0);
            if (p.x > 6.6) return float4(0.90, 0.27, 0.20, 0.5);
            if (p.x < -7.7 && r < 3.3) return p.x < -9.4 && r < 2.0 ? float4(1.0, 0.75, 0.35, 0.0) : float4(0.42, 0.44, 0.54, 1.0);
            if (r > 4.35) return float4(0.90, 0.27, 0.20, 0.5);
            if (abs(p.x + 3.6) < 0.45) return float4(0.90, 0.27, 0.20, 0.5);
            return float4(0.97, 0.94, 0.87, 0.45);
        }
        //@studio
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), pw = 0.55 * uPlay + 0.45 + 0.7 * max(uTouch * 0.6, uSpd);
            float4 col = rail(p, 0.6);
            for (int i = 0; i < 2; i++) {                         // space ahead, in two layers
                float s = 6.0 + 5.0 * float(i); float2 g = float2(p.x + uWalk * (0.35 + 0.25 * float(i)), p.y) / s, c = floor(g);
                float2 o = float2(h2(c + 3.1), h2(c + 9.7)) * 0.7 + 0.15 - fract(g); float z = h2(c + 1.3);
                float tw = 0.5 + 0.5 * sin(uT * 3.0 + z * 40.0), dd = length(o * s);
                float sv = smoothstep(4.0, 14.0, p.x) * smoothstep(13.0, 5.0, abs(p.y)) * step(p.x, xr()) * step(0.45, z);
                col = over(light(mix(float3(0.6, 0.8, 1.0), float3(1.0, 0.85, 0.7), h2(c)) * sv * (0.35 + tw) * (1.5 * exp(-dd * dd * 5.0) + 0.3 * exp(-dd * 1.8))), col);
            }
            // the smoke is the played part: thick and lit by the engine near it, thin and cold far away
            float x = -p.x - 8.0, far = sat(x / 90.0);
            float on = smoothstep(0.0, 5.0, x) * smoothstep(l - 1.0, l + 5.0, p.x);
            float gp3 = 5.2, wx = p.x + uWalk, ci = floor(wx / gp3), sd = 1e3; float3 sn = float3(0.0); float sw = 0.0;
            for (int i = 0; i < 10; i++) {                        // puffs hang where the engine left them, swell and roll
                float f = ci - 2.0 + floor(float(i) * 0.5), g = f * 2.0 + mod(float(i), 2.0), side = mod(float(i), 2.0) * 2.0 - 1.0;
                float2 o = float2((f + 0.2 + 0.6 * h1(g)) * gp3 - uWalk, 0.0); float age = max(-o.x - 7.0, 0.0);
                float grow = 1.0 - exp(-age * 0.055), pr = (1.3 + 3.0 * grow) * (0.75 + 0.5 * h1(g + 5.0)) * smoothstep(0.0, 4.0, age) * smoothstep(105.0, 45.0, age);
                o.y = side * (0.6 + 2.6 * grow * h1(g + 9.0)) + 0.4 * sin(uT * 0.9 + g) + 0.9 * grow;
                float2 q = p - o; float pd = length(q) - pr + 0.45 * (noise(q * 0.9 + g + uT * 0.3) - 0.5) * grow, wt = exp(-pd * 1.6);
                sd = smin(sd, pd, 1.6); sn += wt * float3(q / max(pr, 0.5), 0.75); sw += wt;
            }
            sn = normalize(sn / max(sw, 1e-4) + float3(0, 0, 0.12)); float lit = sat(0.5 + 0.62 * dot(sn, normalize(float3(-0.35, 0.8, 0.45))));
            float3 sc = mix(float3(0.42, 0.42, 0.60), float3(1.0, 0.99, 0.98), lit);
            sc = mix(sc, float3(1.0, 0.50, 0.18) * (0.55 + 0.6 * sat(0.5 + 0.6 * sn.x)) + 0.25 * lit, exp(-max(x - 2.0, 0.0) * 0.085));
            col = over(ink(float3(0.0), 0.22 * exp(-max(sd, 0.0) * 0.9) * on), col);
            col = over(ink(mix(sc, tint(sc), 0.7), sat(0.5 - sd * 1.8) * on * mix(0.97, 0.75, far)), col);
            col = over(ink(tint(mix(float3(1.0, 0.62, 0.30), float3(1.0), 0.3)), cov(bar(p, l, -9.0, 0.7)) * 0.85), col);
            // the flame
            float fx = -p.x - 7.6, L = (13.0 + 12.0 * max(uTouch * 0.6, uSpd)) * pw * (0.92 + 0.08 * sin(uT * 43.0)), ft = fx / L;
            float2 fp = rot(p, -uLean); fp.y += (noise(float2(fx * 0.35 - uT * 22.0, 2.0)) - 0.5) * 2.4 * sat(ft);
            float fw = 3.1 * sqrt(sat(ft * 5.0 + 0.25)) * sqrt(sat(1.0 - ft)), fy = abs(fp.y) / max(fw, 0.01);
            float tb = noise(float2(fx * 0.5 - uT * 26.0, fp.y * 0.8));
            float fl = step(0.0, fx) * step(fx, L) * smoothstep(1.15, 0.2, fy + 0.35 * tb * ft);
            float dia = 0.6 + 0.4 * pow(sat(cos(fx * 1.35 - 0.6)), 4.0) * (1.0 - ft);
            float3 fc3 = float3(3.4, 1.15, 0.22) * fl + float3(1.6, 2.4, 3.6) * fl * smoothstep(0.75, 0.0, fy) * dia * (1.0 - ft);
            float2 gp = p - float2(-11.0, 0); fc3 += float3(0.7, 0.26, 0.06) * pw * exp(-dot(gp * float2(0.7, 1.0), gp * float2(0.7, 1.0)) * 0.030);
            col = over(light(fc3), col);
            for (int i = 0; i < 9; i++) {
                float f = float(i), ph = fract(uT * (1.1 + h1(f)) + h1(f + 3.0)); float2 o = float2(-9.0 - ph * 44.0 * pw, (h1(f + 5.0) - 0.5) * 13.0 * ph);
                float2 q = (p - o) * float2(0.5, 1.0); col = over(light(float3(3.0, 1.3, 0.3) * (1.0 - ph) * exp(-dot(q, q) * 5.0) * step(l, p.x)), col);
            }
            float sh = 0.12 * max(uTouch, uSpd); float2 jit = float2(sin(uT * 71.0), cos(uT * 57.0)) * sh;
            float sz = uPop * (1.0 + 0.16 * uTouch);
            float3x3 R = pose(-0.42, 0.14, uLean + 0.03 * sin(uT * 2.0));
            float roll = 0.35 * sin(uT * 0.8) + uLean * 2.0; float cr = cos(roll), sr = sin(roll);
            R = float3x3(1, 0, 0, 0, cr, -sr, 0, sr, cr) * R;
            col = over(model((p - jit) / sz, R, float3(0.5, 0, 0), 13.0, 0.0, float3(0.5, 0.3, 0.3)), col);
            return half4(col);
        }
        """;

    static final String KOI = """
        float bend(float x) { float k = sat((6.0 - x) / 24.0), a = 0.55 + 0.35 * uPlay + 1.1 * uSpd + 0.35 * uTouch; return sin(uT * 3.4 + uStep * 0.16 - k * 4.2) * a * (0.35 + 3.4 * k * k) ; }
        float map(float3 p, float id) {
            p.z -= bend(p.x);
            float x = p.x, k = sat((8.6 - x) / 20.5);
            float w = 3.7 * pow(sat(sin(pow(k, 0.62) * 2.75 + 0.18)), 0.75) * (1.0 - 0.25 * k) + 0.15;
            float cx = clamp(x, -11.0, 7.6);
            float b = length(float3((x - cx) * 0.9, p.y * 0.86, p.z)) - w * step(-30.0, x) * 0.98;
            float az = abs(p.z);
            float3 f = float3(x - 2.0, p.y + 0.9, az - 2.8); f.xz = rot(f.xz, 0.75 + 0.30 * sin(uT * 2.2 + 1.0) + 0.3 * uTouch);
            float fin = ell(f - float3(-2.6, 0, 1.2), float3(3.9, 0.30, 2.0));
            float3 g = float3(x + 5.2, p.y + 0.7, az - 1.8); g.xz = rot(g.xz, 0.6);
            fin = min(fin, ell(g - float3(-1.3, 0, 0.6), float3(2.2, 0.26, 1.1)));
            float tx = x + 14.6, sp = 0.36 * (-tx + 4.2);
            float tail = max(ell(float3(tx, p.y * 1.0, az - max(sp, 0.0) * 0.82), float3(4.9, 0.45, 1.75)), x + 9.0);
            fin = min(fin, tail);
            float dor = ell(p - float3(-1.5, 3.4, 0), float3(4.6, 1.5, 0.32));
            b = smin(b, min(fin, dor), 0.55);
            b = min(b, length(float3(x - 6.4, p.y - 1.0, az - 2.15)) - 0.72);
            b = smin(b, cap(float3(p.xy, az), float3(8.0, -0.3, 1.3), float3(8.8, -0.9, 2.9), 0.28, 0.12), 0.3);
            return b * 0.8;
        }
        float4 mat(float3 p, float id) {
            p.z -= bend(p.x); float az = abs(p.z);
            if (length(float3(p.x - 6.4, p.y - 1.0, az - 2.15)) < 0.85) return float4(0.05, 0.05, 0.08, 1.0);
            float n = noise(float2(p.x * 0.27 + 5.3, p.z * 0.33 + 2.2));
            float3 wh = float3(1.0, 0.97, 0.93), rd = float3(1.0, 0.30, 0.09);
            float3 c = mix(wh, rd, smoothstep(0.47, 0.53, n + 0.06 * sin(p.x * 0.8)));
            c = mix(c, float3(0.10, 0.09, 0.12), 0.9 * smoothstep(0.74, 0.79, noise(float2(p.x * 0.5 + 1.0, p.z * 0.6 + 8.0))));
            float2 sc = float2(p.x * 1.05, p.z * 1.05); sc.y += 0.5 * mod(floor(sc.x), 2.0);        // scales
            float s = length(fract(sc) - float2(0.75, 0.5)); if (p.x < 4.5 && p.x > -10.0 && az < 3.3) c *= 0.90 + 0.14 * smoothstep(0.75, 0.35, s);
            float fin = max(smoothstep(-10.0, -11.5, p.x), smoothstep(3.7, 4.3, az));
            float ry = 0.5 + 0.5 * sin(atan(p.z, p.x + 9.5) * 46.0);
            c = mix(c, mix(float3(1.0, 0.62, 0.42), float3(1.0, 0.92, 0.86), ry), fin * 0.8);
            return float4(c, 0.75);
        }
        //@studio
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), played = smoothstep(2.0, -10.0, p.x);
            // a stream seen from above; rings from the fish bend everything in it
            float wob = 0.0; float2 dv = float2(0.0);
            for (int i = 0; i < 3; i++) { float ph = fract(uT * 0.42 + float(i) / 3.0), rr = 5.0 + 30.0 * ph, q = length(p * float2(1.0, 1.5) + float2(4.0, 0)); float rg = exp(-sq((q - rr) * 0.55)) * (1.0 - ph) * (0.35 + 0.8 * max(uTouch, uSpd)); wob += rg; dv += normalize(p + 0.01) * rg * 1.4; }
            float2 w = p + dv; float ed = 0.7 * (noise(float2(w.x * 0.14 + uT * 0.35, 1.0)) - 0.5) * 2.0;
            float d = bar(w, l, r, 4.4 + ed);
            float2 cu = float2((w.x + uWalk * 0.4) * 0.20, w.y * 0.26); cu += 0.55 * float2(noise(cu * 1.6 + uT * 0.4), noise(cu * 1.6 + 7.0 - uT * 0.35));
            float v1 = noise(cu * 2.3 + float2(uT * 0.30, 0)), v2 = noise(cu * 2.3 + float2(-uT * 0.24, 5.0));
            float ca = pow(1.0 - abs(v1 - v2) * 1.0, 9.0);
            float3 wc = mix(float3(0.02, 0.26, 0.40), float3(0.08, 0.62, 0.66), sat(0.5 + w.y * 0.10)) + float3(0.55, 0.95, 0.88) * ca * 0.42;
            float4 col = ink(float3(0.0), 0.26 * exp(-max(d, 0.0) * 0.7));
            col = over(ink(mix(float3(0.75, 0.90, 0.95), tint(wc), played), sat(0.5 - d * 1.2) * mix(0.24, 0.90, played)), col);
            col = over(ink(float3(0.85, 1.0, 0.98), smoothstep(0.5, 0.0, abs(d + 0.5)) * mix(0.30, 0.70, played)), col);
            col = over(light(float3(0.7, 1.0, 1.0) * wob * 0.8 * sat(0.6 - d)), col);
            // a lotus leaf and petals drift by where the video has yet to go
            for (int i = 0; i < 4; i++) {
                float f = float(i), px = mix(l, r, 0.16 + 0.24 * f) + 1.5 * sin(uT * 0.4 + f), nr = exp(-px * px * 0.004);
                float2 q = p - float2(px, (h1(f) - 0.5) * 4.5 + nr * 8.0 * sign(h1(f) - 0.5)); q = rot(q, uT * 0.12 + f * 2.0 + uWalk * 0.01);
                float an = atan(q.y, q.x), rr = 2.7 + 0.9 * h1(f + 4.0), ld = max(length(q) - rr, rr * 0.5 - abs(an) * rr * 2.2);
                float3 lc = mix(float3(0.16, 0.50, 0.26), float3(0.46, 0.80, 0.38), sat(0.5 + 0.5 * q.y / rr)); lc *= 0.88 + 0.22 * smoothstep(0.6, 1.0, abs(cos(an * 4.5)));
                col = over(ink(float3(0.0, 0.05, 0.08), 0.35 * smoothstep(1.2, -1.0, length(q - float2(0.5, -0.8)) - rr)), col);
                col = over(ink(lc, cov(ld)), col);
            }
            float sc = uPop * (0.95 + 0.16 * uTouch);
            float3x3 R = pose((1.0 - uYaw) * 1.5708, 0.98, uLean * 0.4);
            float2 sp = (p - float2(1.2, -3.0)) / sc; sp.y -= 0.85 * bend(sp.x * uYaw) * uYaw * -1.0;
            col = over(ink(float3(0.0, 0.06, 0.12), 0.36 * smoothstep(4.0, -2.0, max(length(sp * float2(0.32, 1.0)) - 3.0, -9.0))), col);
            col = over(model(p / sc, R, float3(-3.5, 0, 0), 17.0, 0.0, float3(0.15, 0.55, 0.60)), col);
            return half4(col);
        }
        """;

    // ---- light ----------------------------------------------------------------------------------

    static final String AURORA = """
        float3 curtain(float2 p, float f, float3 lo, float3 hi) {
            float x = p.x + uWalk * 0.25 * f, sw = 6.0 * (noise(float2(x * 0.035 + f * 9.0, uT * 0.16 + f)) - 0.5);
            float fold = noise(float2((x + sw * 2.0) * 0.12 + f * 31.0, uT * 0.30));
            float ray = 0.45 + 0.85 * noise(float2((x + sw) * 0.85 + f * 13.0, uT * 0.55)) * noise(float2((x - sw) * 0.33, uT * 0.4 + 4.0));
            float H = (7.0 + 13.0 * fold) * (1.0 + 0.55 * uTouch + 0.5 * uSpd), base = 0.6 + sw * 0.32, y = (p.y - base) / H;
            float v = smoothstep(-0.07, 0.05, y) * exp(-max(y, 0.0) * 3.0) * (0.45 + 1.1 * fold);
            return mix(lo, hi, sat(y * 1.7)) * v * ray;
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), k = sat((p.x - l) / max(-l, 1.0));
            float4 col = rail(p, 0.6);
            float2 g = p / 5.0 + float2(l * -0.2, 0.0), c = floor(g); float z = h2(c + 2.0); float2 o = float2(h2(c + 5.0), h2(c + 8.0)) * 0.7 + 0.15 - fract(g);
            float dd = length(o) * 5.0;                           // stars stay where they are; the aurora passes over them
            col = over(light(float3(0.85, 0.92, 1.0) * step(0.55, z) * step(0.5, p.y) * (0.35 + 0.65 * sin(uT * 2.0 + z * 60.0) * sin(uT * 2.0 + z * 60.0)) * 1.3 * exp(-dd * dd * 7.0) * smoothstep(20.0, 5.0, p.y) * step(l, p.x) * step(p.x, r)), col);
            float on = smoothstep(l - 1.0, l + 22.0, p.x) * smoothstep(5.0, -7.0, p.x), nr = 0.50 + 0.70 * exp(p.x * 0.022);
            float3 a = float3(0.0); float2 m = float2(p.x + (p.y < 0.0 ? 1.2 * sin(p.y * 2.4 + uT * 2.0) : 0.0), p.y < 0.0 ? -p.y * 1.9 : p.y);   // and it is mirrored in still water
            a += curtain(m, 1.0, float3(0.22, 0.95, 0.42), float3(0.10, 0.55, 0.42));
            a += curtain(m * float2(0.8, 0.9), 2.0, float3(0.25, 0.85, 0.55), float3(0.62, 0.16, 0.36));
            a += curtain(m * float2(1.3, 1.25), 3.0, float3(0.55, 0.95, 0.35), float3(0.70, 0.18, 0.28)) * 0.8;
            a = mix(a, uTint.rgb * dot(a, float3(0.45)) * 1.5, uTint.a);
            float refl = p.y < 0.0 ? 0.42 * exp(p.y * 0.30) : 1.0;
            col = over(ink(float3(0.0, 0.03, 0.08), 0.30 * on * exp(-abs(p.y) * 0.16)), col);
            col = over(light(a * 2.6 * on * nr * refl), col);
            float lc = bar(p, l, 0.0, 0.8);
            col = over(light(float3(0.25, 0.8, 0.45) * 0.35 * exp(-max(lc, 0.0) * 0.8)), col);
            col = over(ink(tint(mix(float3(0.55, 0.82, 0.70), float3(0.93, 0.99, 0.93), k)), cov(lc)), col);
            // the playhead: a small moon, lit from its own aurora
            float rd = (3.5 + 1.5 * uTouch) * uPop, dm = length(p) - rd;
            col = over(light(float3(0.75, 0.85, 0.80) * (0.22 + 0.25 * uTouch) * exp(-max(dm, 0.0) * 0.30)), col);
            float3 n = float3(p / rd, 0.0); n.z = sqrt(sat(1.0 - dot(n.xy, n.xy)));
            float cr = fbm(rot(n.xy, 0.4) * 2.1 + n.z + 3.0), sh = sat(dot(n, normalize(float3(-0.55, 0.5, 0.65)))), rm = sq(1.0 - n.z);
            float3 mc = mix(float3(0.70, 0.70, 0.68), float3(1.0, 0.98, 0.94), smoothstep(0.35, 0.60, cr)) * (0.30 + 0.85 * sh) + float3(0.35, 0.8, 0.5) * rm * 0.4;
            col = over(ink(mc, cov(dm)), col);
            return half4(col);
        }
        """;

    static final String HEARTBEAT = """
        float beat() { return fract(uT * 1.05 + uHold * 0.55); }
        float pump() { float b = beat(); return exp(-b * 11.0) + 0.62 * exp(-abs(b - 0.24) * 17.0); }
        float map(float3 p, float id) {
            float2 q = p.xy / 11.6; q.x = abs(q.x); q.y += 0.52; float d;
            if (q.y + q.x > 1.0) d = length(q - float2(0.25, 0.75)) - 0.3536;
            else { float2 a = q - float2(0, 1); float m = max(q.x + q.y, 0.0) * 0.5; float2 b = q - m; d = sqrt(min(dot(a, a), dot(b, b))) * sign(q.x - q.y); }
            d *= 11.6; float th = 3.5; float2 w = float2(d + th, abs(p.z) * 1.05);
            return (length(max(w, 0.0)) + min(max(w.x, w.y), 0.0) - th) * 0.8 - 0.5;
        }
        float4 mat(float3 p, float id) { return float4(mix(float3(0.80, 0.08, 0.11), float3(0.95, 0.22, 0.22), sat(0.5 + p.y * 0.09)), 0.6); }
        //@studio
        float ecg(float x) {
            float k = fract(x), y = 0.13 * exp(-sq((k - 0.18) * 26.0)) - 0.16 * exp(-sq((k - 0.31) * 36.0));
            return y + 1.0 * exp(-sq((k - 0.38) * 34.0)) - 0.36 * exp(-sq((k - 0.455) * 34.0)) + 0.24 * exp(-sq((k - 0.70) * 15.0));
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), pu = pump(), per = 31.0, amp = (10.5 + 3.0 * uTouch) * smoothstep(-3.0, -14.0, p.x) * smoothstep(l, l + 10.0, p.x);
            float4 col = rail(p, 0.6);
            // the trace is written at the heart and drifts away from it, cooling as it goes
            float ph = p.x / per + uT * 0.42, d = 1e3;
            float s0 = (floor((p.x + uT * 0.42 * per) / 0.7) - 7.0) * 0.7 - p.x - uT * 0.42 * per;   // fixed to the curve, not to the pixel
            float2 q0 = float2(s0, ecg(ph + s0 / per) * amp);
            for (int i = 1; i <= 16; i++) {                       // the true distance to the curve, so the spikes stay sharp
                float ox = s0 + 0.7 * float(i); float2 q1 = float2(ox, ecg(ph + ox / per) * amp), pa = float2(0.0, p.y) - q0, ba = q1 - q0;
                d = min(d, length(pa - ba * sat(dot(pa, ba) / dot(ba, ba)))); q0 = q1;
            }
            float on = smoothstep(l - 0.5, l + 1.0, p.x) * step(p.x, 0.5), age = sat(-p.x / 170.0);
            col = over(ink(float3(0.10, 0.0, 0.03), 0.30 * on * exp(-d * 0.35)), col);
            float wv = exp(-sq((-p.x - 60.0 * beat()) * 0.10)) * (1.0 - beat());             // each beat sends light down the line
            float3 hue = tint(float3(0.93, 0.17, 0.20));
            col = over(light(hue * on * ((0.25 + 1.3 * wv) * exp(-d * 0.75)) * mix(1.0, 0.55, age)), col);
            col = over(ink(mix(hue, float3(1.0, 0.90, 0.86), 0.12 + 0.75 * wv), on * cov(d - mix(0.80, 0.55, age))), col);
            float s = uPop * (0.86 + 0.13 * pu + 0.16 * uTouch); float2 q = rot(p, -uLean) / (s * float2(1.0 + 0.04 * pu, 1.0 - 0.02 * pu));
            col = over(model(q, pose(0.45 * sin(uT * 0.9) + uLean, 0.12, 0.0), float3(0), 11.0, 0.0, float3(0.7, 0.25, 0.22)), col);
            return half4(col);
        }
        """;

    static final String COMET = """
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), e = max(uTouch * 0.7, uSpd), x = -p.x;
            float4 col = rail(p, 0.6);
            float on = smoothstep(l - 0.5, l + 3.0, p.x);
            col = over(ink(mix(float3(0.55, 0.62, 0.78), float3(0.95, 0.98, 1.0), exp(p.x * 0.02)) * mix(float3(1.0), uTint.rgb, uTint.a * 0.6), cov(bar(p, l, 0.0, 0.75))), col);
            // two tails, like a real one: a straight blue ion tail and a wide warm dust tail
            float L = 62.0 + 50.0 * e, a = max(x, 0.0) / L, front = smoothstep(-3.5, 2.0, x);
            float2 fl = float2(p.x * 0.055 + uT * 2.3, p.y * 0.30 * (1.0 - 0.5 * sat(a)));
            float n = fbm(fl + 0.7 * noise(fl * 2.1 + uT)), n2 = fbm(fl * float2(0.7, 1.5) + 11.0 + uT * 0.7);
            float wI = 2.0 + 2.6 * a, yI = p.y + (n - 0.47) * 5.0 * sat(a * 2.0);
            float ion = exp(-yI * yI / (wI * wI)) * exp(-a * 2.3) * (0.45 + 1.25 * n);
            float wD = 2.6 + 9.0 * a, yD = p.y - 5.5 * a * a * 2.0 - 2.0 * a + (n2 - 0.47) * 6.0 * sat(a * 2.0);
            float dust = exp(-yD * yD / (wD * wD)) * exp(-a * 2.9) * smoothstep(0.15, 0.75, n2) * 1.5;
            float fil = pow(sat(1.0 - abs(n - 0.48) * 9.0), 3.0) * exp(-yI * yI / (wI * wI * 1.6)) * exp(-a * 2.0);
            float3 g = float3(0.30, 0.52, 0.86) * ion * 2.0 + float3(0.96, 0.80, 0.60) * dust * 1.5 + float3(0.65, 0.82, 1.0) * fil * 0.35;
            g = mix(g, uTint.rgb * dot(g, float3(0.5)), uTint.a);
            col = over(ink(float3(0.0, 0.01, 0.06), 0.35 * on * front * exp(-abs(p.y) * 0.18) * exp(-a)), col);
            col = over(light(g * front * on), col);
            for (int i = 0; i < 16; i++) {                        // sparks shed by the head
                float f = float(i), ph = fract(uT * (0.45 + 0.65 * h1(f)) + h1(f + 2.0)), s = 0.45 + 0.8 * h1(f + 7.0);
                float2 q = p - float2(-2.0 - ph * L * 0.85, (h1(f + 4.0) - 0.42) * 17.0 * ph + 0.8 * sin(uT * 3.0 + f)); q.x *= 0.45;
                float tw = 0.6 + 0.4 * sin(uT * 17.0 + f * 5.0);
                col = over(light(mix(float3(0.6, 0.85, 1.0), float3(1.0, 0.75, 0.45), h1(f + 9.0)) * on * tw * (1.0 - ph) * (2.6 * exp(-dot(q, q) * 7.0 / (s * s)) + 0.3 * exp(-dot(q, q) * 1.2))), col);
            }
            // the head: a coma pushed back by the wind, an icy core, one clean flare
            float2 c = p; c.x *= c.x > 0.0 ? 1.45 : 0.72; float hd = length(c), hr = length(p);
            col = over(light(float3(0.42, 0.86, 0.72) * (0.85 + 0.7 * uTouch) * exp(-hd * 0.26) + float3(0.8, 0.95, 1.0) * 1.7 * exp(-hd * hd * 0.045)), col);
            float rd = (3.5 + 1.3 * uTouch) * uPop, dm = hr - rd; float3 nn = float3(p / rd, 0.0); nn.z = sqrt(sat(1.0 - dot(nn.xy, nn.xy)));
            float2 ro = nn.xy / (1.0 + nn.z) * 2.2 + float2(-uT * 0.7, uT * 0.2); float ck = fbm(ro * 1.7), cr = 0.35 * ck;
            float3 ic = mix(float3(0.66, 0.84, 0.86), float3(1.0, 0.99, 0.96), sat(dot(nn, normalize(float3(0.6, 0.45, 0.6))) * 1.1)) + cr * float3(0.5, 0.35, 0.2);
            col = over(ink(ic, cov(dm)), col);
            float fw = 22.0 + 16.0 * uTouch;
            col = over(light(float3(0.50, 0.80, 1.0) * (0.5 + uTouch) * exp(-abs(p.y) * 2.6) * sq(sat(1.0 - abs(p.x) / fw)) + float3(0.8, 0.9, 1.0) * 0.4 * exp(-abs(p.x) * 3.0) * sq(sat(1.0 - abs(p.y) / (0.5 * fw)))), col);
            return half4(col);
        }
        """;

    private static final String[] ALL = {null, DUCK, CAT, ANIME, SNAIL, CUTE, GLASS, ARCADE, ROCKET, KOI, AURORA, HEARTBEAT, COMET,
            SeekBarScenes.THREAD, SeekBarScenes.WEB, SeekBarScenes.OOZE, SeekBarScenes.KATANA, SeekBarScenes.CHASE, SeekBarScenes.STRETCH, SeekBarScenes.CHARGE};

    static String source(int style) {
        if (style > CustomCharacter.STYLE) return ExtraShaders.source(style);
        return LIB + ALL[style].replace("//@studio", STUDIO);
    }
}
