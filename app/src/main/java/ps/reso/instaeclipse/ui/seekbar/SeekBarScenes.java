package ps.reso.instaeclipse.ui.seekbar;

/** More seek bar designs, on top of the helpers in {@link SeekBarShaders}: flat, printed and made of stuff. */
final class SeekBarScenes {

    private SeekBarScenes() {}

    /** A needle sewing a red running stitch along a strip of denim. */
    static final String THREAD = """
        float sg(float2 p, float2 a, float2 b, float ra, float rb) { float2 pa = p - a, ba = b - a; float h = sat(dot(pa, ba) / dot(ba, ba)); return length(pa - ba * h) - mix(ra, rb, h); }

        float4 yarn(float along, float d, float w, float3 c) {           // twisted thread, lit from above
            float v = d / w, tw = sin(along * 3.4 + v * 2.2);
            return ink(c * (0.72 + 0.34 * sqrt(max(0.0, 1.0 - v * v)) + 0.13 * tw), cov(abs(d) - w));
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), wx = p.x + uWalk, sew = 1.0 - sat(uTouch) * (1.0 - uSpd);
            float3 red = tint(float3(0.86, 0.17, 0.15));
            // the strip: twill weave, a folded edge, a slight pucker around the needle
            float pk = 0.5 * exp(-p.x * p.x * 0.05) * sin(uWalk * 1.047);
            float2 f = float2(p.x, p.y - pk);
            float d = bar(f, l - 3.0, r + 3.0, 4.1); d = max(d, abs(f.y) - 3.5);
            d += 0.16 * noise(float2(wx * 2.4, sign(f.y) * 4.0));
            float4 col = ink(float3(0.0), 0.42 * exp(-max(bar(p + float2(0, 0.9), l - 3.0, r + 3.0, 3.4), 0.0) * 0.8));
            float tw = fract((wx + f.y) * 0.62), wv = 0.5 + 0.5 * sin((wx - f.y) * 5.0);
            float3 den = mix(float3(0.13, 0.20, 0.34), float3(0.27, 0.38, 0.56), smoothstep(0.15, 0.5, tw) * smoothstep(1.0, 0.7, tw) * (0.65 + 0.35 * wv));
            den *= 0.90 + 0.22 * noise(float2(wx * 0.35, f.y * 0.7)) + 0.035 * f.y;
            den = mix(den, float3(0.40, 0.52, 0.70), 0.55 * smoothstep(0.6, 0.0, abs(d + 0.35)));
            col = over(ink(den, cov(d)), col);
            // still to sew: a chalk line of dashes
            float gap = 6.0, u = mod(wx, gap), cell = floor(wx / gap);
            float ch = max(abs(f.y) - 0.24, abs(u - 3.0) - 1.5) + 0.35 * (noise(float2(wx * 2.5, f.y * 4.0)) - 0.5);
            col = over(ink(float3(0.93, 0.94, 0.90), cov(ch) * 0.55 * step(0.5, p.x) * step(p.x, r)), col);
            // sewn: each stitch goes in, pulls the cloth down at both ends and pops up in between
            float x0 = cell * gap - uWalk, a = x0 + 0.9, b = min(x0 + 5.1, -0.4);
            if (p.x < 0.6 && a > l - 0.5 && b > a) {
                float s = sat((p.x - a) / max(b - a, 0.01)), puff = 4.0 * s * (1.0 - s), th = 0.62 + 0.42 * puff, cy = 0.22 * puff;
                float in1 = min(length(f - float2(a, 0)), length(f - float2(b, 0)));
                col = over(ink(float3(0.03, 0.05, 0.10), 0.75 * smoothstep(1.35, 0.3, in1) * cov(d)), col);
                float2 q0 = float2(p.x - clamp(p.x, a, max(b, a + 0.01)), f.y - cy); float sd = length(q0) - th;
                col = over(ink(float3(0.0, 0.01, 0.04), 0.50 * smoothstep(1.1, -0.2, length(q0 + float2(0, 0.55)) - th)), col);
                float v = clamp(q0.y / th, -1.0, 1.0);
                float3 y = red * (0.62 + 0.42 * smoothstep(-1.0, 0.6, v) + 0.16 * sin(p.x * 4.2 - v * 1.9)) * (0.80 + 0.20 * puff);
                y += 0.16 * smoothstep(0.35, 0.0, abs(v - 0.42)) * puff;
                col = over(ink(y, cov(sd)), col);
            }
            // the needle rides in and out of the cloth in step with the distance sewn
            float ph = uWalk * 6.2832 / gap, dip = sin(ph) * sew, sc = uPop * (1.0 + 0.10 * uTouch);
            float ang = 0.13 * cos(ph) * sew + 0.42 * (1.0 - sew) + uLean * 0.5, up = 5.5 * (1.0 - sew);
            float2 q = rot(p - float2(0.0, up + 0.5 * dip), -ang) / sc;
            if (uYaw < 0.0) q.x += 6.0 * -uYaw;
            float len = 21.0, x = q.x - 13.0;                              // tip in front, eye behind
            float nx = sat((x + len) / len), w = 0.88 * smoothstep(0.0, 0.42, 1.0 - nx) + 0.10; w *= 0.86 + 0.34 * smoothstep(0.16, 0.05, nx);
            float nd = max(abs(q.y) - w, max(x, -x - len));
            nd = smax(nd, length(float2(max(abs(x + len - 1.6) - 2.2, 0.0) * step(x + len, 1.6), q.y)) - 1.2, 0.3);
            float eye = length(float2(max(abs(x + len - 2.2) - 1.1, 0.0), q.y)) - 0.36;
            float hgt = 1.5 + 1.5 * dip - 0.34 * max(q.x, -4.0) * (0.55 - 0.45 * dip) * sew + 3.0 * (1.0 - sew);   // above the cloth or under it
            float on = max(smoothstep(-0.25, 0.25, hgt), 1.0 - cov(d));
            float2 so = q + float2(-0.5, 1.0 + 0.9 * max(hgt, 0.0) + up * 0.6);
            float ns = max(abs(so.y) - w, max(so.x - 13.0, -so.x - 8.0));
            // the loose end: from the last stitch up through the eye, slack at rest, tight when pulled
            float2 e = rot(float2(13.0 - len + 2.2, 0) * sc, ang) + float2(uYaw < 0.0 ? 6.0 * uYaw : 0.0, up + 0.5 * dip), s0 = float2(max(-gap * fract(uWalk / gap) - 0.9, l), 0.0);
            float slack = (4.2 + 1.2 * sin(uT * 1.7)) * (1.0 - 0.75 * uSpd) * (1.0 - 0.35 * uTouch), best = 1e3, al = 0.0;
            float2 m1 = float2(s0.x - 5.0, s0.y + slack * 1.6), m2 = float2(e.x - 7.0, e.y + slack * 1.5), pr = s0;
            if (abs(p.x + 10.0) < 26.0) for (int i = 1; i <= 14; i++) {
                float t = float(i) / 14.0, v = 1.0 - t;
                float2 c = s0 * v * v * v + m1 * 3.0 * v * v * t + m2 * 3.0 * v * t * t + e * t * t * t;
                float2 pa = p - pr, ba = c - pr; float h = sat(dot(pa, ba) / dot(ba, ba)); float dd = length(pa - ba * h);
                if (dd < best) { best = dd; al = (t + h / 14.0) * 20.0; }
                pr = c;
            }
            col = over(ink(float3(0.0), 0.34 * smoothstep(1.3, -0.2, ns) * on * cov(d)), col);
            float live = step(l + 1.0, 0.0);
            col = over(ink(float3(0.05, 0.0, 0.02), 0.40 * cov(best - 0.72) * live), col);
            float v = q.y / max(w, 0.05);
            float3 st = mix(float3(0.42, 0.46, 0.52), float3(0.93, 0.95, 0.98), smoothstep(-0.7, 0.45, v)); st = mix(st, float3(0.30, 0.33, 0.40), smoothstep(0.55, 1.0, v)); st += 0.6 * smoothstep(0.20, 0.0, abs(v - 0.25));
            col = over(ink(float3(0.05, 0.07, 0.12), 0.7 * cov(max(nd - 0.22, -eye)) * on), col);
            col = over(ink(st, cov(max(nd, -eye)) * on), col);
            // cloth lifting over the hidden part
            col = over(ink(float3(0.55, 0.66, 0.82), 0.42 * smoothstep(1.4, 0.0, abs(q.y - 0.4)) * smoothstep(0.0, 2.0, -x)* step(x, 0.0) * (1.0 - on)), col);
            col = over(yarn(al, best * sign(p.y - e.y + 0.01), 0.50, red) * live, col);
            return half4(col);
        }
        """;

    /** A red and blue spider runs along its own thread and leaves a web hanging behind it. An original character. */
    static final String WEB = """
        float sg(float2 p, float2 a, float2 b, float ra, float rb) { float2 pa = p - a, ba = b - a; float h = sat(dot(pa, ba) / dot(ba, ba)); return length(pa - ba * h) - mix(ra, rb, h); }

        const float3 INKC = float3(0.05, 0.05, 0.10);
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), wx = p.x + uWalk;
            float hang = sat(uTouch) * (1.0 - 0.6 * uSpd);
            // the thread, and the netting it has spun so far
            float tr = 0.5 * exp(-abs(p.x) * 0.10) * sin(uT * 16.0 - abs(p.x) * 0.5) * max(uSpd, uTouch * 0.5);
            float2 w = float2(p.x, p.y - tr);
            float d0 = bar(w, l, r, 0.42), d1 = bar(w, l, 0.0, 0.62);
            float4 col = ink(float3(0.0), 0.34 * exp(-max(d0, 0.0) * 0.7));
            float gap = 13.0, ix = floor(wx / gap), a = ix * gap - uWalk, u = (p.x - a) / gap, bow = 4.0 * u * (1.0 - u);
            if (a > l - 0.5 && p.x < 0.0 && w.y < 0.6) {
                float full = sat((-a - 2.0) / gap), n = 1e3, sway = 0.25 * sin(uT * 1.6 + ix * 1.3);
                for (int i = 1; i <= 3; i++) { float f = float(i); n = min(n, abs(w.y + f * 1.55 * (0.25 + 0.75 * bow) * full + sway * f * 0.3) - 0.11); }
                float2 c0 = float2(p.x - a - gap * 0.5, w.y);
                for (int i = 0; i < 5; i++) { float f = float(i) - 2.0; n = min(n, abs(c0.x + f * (0.6 - w.y * 0.72)) * 0.8 - 0.10); }
                n = max(n, -(w.y + 5.0 * (0.25 + 0.75 * bow) * full));
                col = over(ink(float3(0.0), 0.30 * smoothstep(1.0, 0.0, n) * full), col);
                col = over(ink(tint(float3(0.93, 0.95, 1.0)), sat(cov(n)) * full * 0.80), col);
            }
            float tw = 0.85 + 0.15 * sin(wx * 2.6 + w.y * 3.0);
            col = over(ink(float3(1.0), cov(d0) * 0.35), col);
            col = over(ink(tint(float3(0.97, 0.98, 1.0)) * tw, cov(d1)), col);
            float kn = length(float2(mod(wx, gap) - (mod(wx, gap) > gap * 0.5 ? gap : 0.0), w.y)) - 0.95;
            col = over(ink(tint(float3(1.0)), cov(kn) * step(p.x, 0.0) * step(l - 1.0, p.x)), col);

            float sc = uPop * (1.0 + 0.12 * uTouch), swing = uLean * 1.6 + 0.10 * sin(uT * 2.6) * hang, lift = 2.5 * hang;
            // held: it hangs from a line shot straight up
            float2 top = float2(-swing * 30.0, 36.0), bot = float2(0.0, 11.0 + lift);
            float ln = sg(p, bot, top, 0.40, 0.30);
            col = over(ink(float3(0.0), 0.35 * hang * smoothstep(1.2, 0.0, ln)), col);
            col = over(ink(float3(0.97, 0.98, 1.0), cov(ln) * smoothstep(0.02, 0.25, hang) * smoothstep(36.0, 28.0, p.y)), col);
            float run = sin(uStep * 0.9) * uPlay * (1.0 - hang);
            float2 q = rot(p - float2(0.0, 6.4 + lift + 0.35 * abs(run)), -swing) / sc;
            float yw = max(abs(uYaw), 0.15) * (uYaw < 0.0 ? -1.0 : 1.0); q.x /= mix(yw, yw < 0.0 ? -1.0 : 1.0, 0.0);
            if (dot(q, q) > 560.0) return half4(col);
            float legs = 1e3, joint = 1e3;
            for (int i = 0; i < 8; i++) {                                  // four a side; each foot plants, holds and reaches again
                float k = float(i), side = i < 4 ? -1.0 : 1.0, j = i < 4 ? k : k - 4.0;
                float ph = fract(uStep / 7.5 + mod(k, 2.0) * 0.5 + j * 0.12), sw = sat((ph - 0.55) / 0.45), sx = (ph < 0.55 ? mix(1.7, -1.7, ph / 0.55) : mix(-1.7, 1.7, sw * sw * (3.0 - 2.0 * sw))) * uPlay;
                float2 h = float2(side * (1.2 + j * 0.75), -0.5 + 0.35 * j);
                float2 ft = float2(side * (4.0 + j * 3.1) + sx, -6.0 + 2.0 * sin(sw * 3.1416) * uPlay);
                float2 hf = float2(side * (6.6 + j * 1.5), -6.4 + j * 3.6 + 0.8 * sin(uT * 3.0 + k));
                ft = mix(ft, hf, hang);
                float2 kn2 = mix(h, ft, 0.45) + float2(side * 1.2, mix(5.4 + j * 0.6, 2.2, hang));
                legs = min(legs, min(sg(q, h, kn2, 0.95, 0.72), sg(q, kn2, ft, 0.72, 0.34)));
                joint = min(joint, length(q - ft) - 0.75);
            }
            float bd = length((q - float2(-0.4, 0.9)) / float2(1.0, 0.93)) - 5.2;
            float al = min(min(legs, bd), joint);
            float2 g = p * float2(0.12, 0.9); col = over(ink(float3(0.0), 0.34 * exp(-dot(g, g)) * (1.0 - hang)), col);
            col = over(ink(float3(1.0), cov((al - 1.05) * sc) * 0.92), col);        // printed-sticker edge
            col = over(ink(INKC, cov((al - 0.55) * sc)), col);
            float3 blue = float3(0.10, 0.26, 0.66), red = float3(0.87, 0.10, 0.13);
            col = over(ink(mix(blue, float3(0.24, 0.45, 0.88), step(0.0, sin(q.x * 1.3 - q.y * 0.8))), cov(legs * sc)), col);
            col = over(ink(red, cov(joint * sc)), col);
            if (bd < 0.6) {
                float2 b = q - float2(-0.4, 0.9);
                float2 dt = fract(rot(p, 0.6) * 1.15) - 0.5; float shade = smoothstep(1.5, -5.0, b.y + b.x * 0.3 * -1.0);
                float3 c = mix(red, float3(0.55, 0.03, 0.10), step(length(dt), 0.62 * shade));             // comic print dots
                c = mix(c, float3(1.0, 0.42, 0.36), cov(sg(b, float2(-3.0, 2.6), float2(-1.3, 3.8), 0.42, 0.42)));
                c = mix(c, blue, cov(length((b - float2(0.0, -5.4)) / float2(1.25, 0.8)) - 2.6));
                col = over(ink(c, cov(bd * sc)), col);
                float op = mix(1.0, 0.10, uBlink), wd = 1.0 + 0.22 * uTouch;             // four eyes, two big and two small
                float2 e = b - float2(0.9, 0.2), e2 = float2(abs(e.x) - 1.95, e.y);
                float ey = length(e2 / float2(1.0, op)) - 1.62 * wd, es = length(float2(abs(e.x) - 3.05, e.y - 2.55) / float2(1.0, op)) - 0.42;
                col = over(ink(INKC, cov((min(ey, es) - 0.45) * sc)), col);
                col = over(ink(float3(1.0), cov(min(ey, es) * sc)), col);
                float2 lk = float2(0.35, 0.05 + 0.35 * uTouch);
                float pu = length(e2 - float2(e.x > 0.0 ? lk.x : -lk.x, lk.y)) - 1.12;
                col = over(ink(INKC, cov(max(pu, ey) * sc)), col);
                col = over(ink(float3(1.0), cov(length(e2 - float2(e.x > 0.0 ? lk.x : -lk.x, lk.y) - float2(-0.3, 0.38)) - 0.30) * step(0.5, op)), col);
                float mo = uTouch > 0.35 ? length((e - float2(0, -2.55)) / float2(1.1, 0.8)) - 0.8 : max(abs(length(e - float2(0, -1.6)) - 1.0) - 0.22, e.y + 2.05);
                col = over(ink(INKC, cov(mo * sc)), col);
            }
            return half4(col);
        }
        """;

    /** Living black ooze that crawls along the bar, with tendrils that feel ahead of it. An original character. */
    static final String OOZE = """
        float field(float2 p) {
            float l = xl(), wx = p.x + uWalk, e = max(uSpd, uTouch * 0.8), n = uT * 0.8;
            // the pool it has already covered: lumpy, thicker near the head
            float th = 1.15 + 0.75 * noise(float2(wx * 0.30, n * 0.6)) + 0.35 * sin(wx * 0.42 + uT * 1.4) + 2.6 * exp(min(p.x, 0.0) * 0.12);
            float d = bar(p, l - 1.0, 1.0, th);
            float gap = 8.5, ix = floor(wx / gap);                         // drips that swell, stretch and let go
            float k = h1(ix), cx = (ix + 0.25 + 0.5 * k) * gap - uWalk, ph = fract(uT * (0.16 + 0.16 * k) + k * 7.0);
            if (cx < -7.0 && cx > l + 1.0) {
                float len = 5.2 * ph * ph * (0.5 + 0.7 * h1(ix + 4.0)), y = clamp(p.y, -len - 0.8, 0.0);
                d = smin(d, length(float2(p.x - cx, p.y - y)) - (0.95 - 0.55 * ph * sat(-y / (len + 0.8)) + 0.25 * smoothstep(-len + 0.3, -len - 0.8, y)) * smoothstep(1.0, 0.9, ph), 1.6);
            }
            if (dot(p - float2(0, 6), p - float2(0, 6)) > 680.0) return d;       // the head and its tendrils are only here
            float sc = uPop, sq1 = 1.0 + 0.30 * uSpd;
            float2 q = (p - float2(0.0, 5.0 + 1.4 * uTouch)) / sc;
            float an = atan(q.y, q.x), wob = 0.32 * sin(an * 3.0 + uT * 2.3) + 0.26 * sin(an * 5.0 - uT * 3.1) + e * 0.45 * sin(an * 9.0 + uT * 9.0);
            d = smin(d, (length(q / float2(sq1, 1.0 / sqrt(sq1))) - 5.7 - 0.9 * uTouch - wob) * sc, 3.6);
            float dir = uYaw < 0.0 ? -1.0 : 1.0;
            for (int i = 0; i < 6; i++) {                                  // tendrils: two feel ahead, the others writhe over the head
                float f = float(i), a0 = i < 2 ? 0.05 + 0.55 * f : 0.75 + 0.52 * f, ln = (i < 2 ? 8.5 : 6.0) * (0.55 + 0.35 * sin(uT * (1.3 + 0.25 * f) + f * 2.0) + 0.75 * e);
                float2 u = float2(cos(a0), sin(a0)); u.x *= dir; float2 v = q - u * 4.6;
                float s = clamp(dot(v, u), 0.0, ln), c = dot(v, float2(-u.y, u.x)) - 1.7 * sin(s * 0.55 - uT * 3.4 + f * 1.7) * (s / 8.0);
                d = smin(d, (length(float2(dot(v, u) - s, c)) - mix(1.35, 0.22, s / ln)) * 0.85, 1.5);
            }
            return d;
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float4 col = rail(p, 0.8);
            float d = field(p), px = 1.0 / uU;
            col = over(ink(float3(0.0), 0.32 * exp(-max(field(p + float2(0.4, 1.0)), 0.0) * 0.8)), col);
            col = over(ink(tint(float3(0.62, 0.68, 0.78)), cov(d - 0.20) * 0.85), col);              // thin wet edge, visible on black
            if (d < 0.5) {
                float e = 0.35; float2 g = float2(field(p + float2(e, 0)) - d, field(p + float2(0, e)) - d) / e;
                float h = sat(1.0 + d / 2.6), s = h * h; g *= s / max(length(g), 0.6);
                float3 n = normalize(float3(g, 1.05 - s * 0.75 + 0.05)), rf = reflect(float3(0, 0, -1), n);
                float3 c = float3(0.022, 0.024, 0.034);
                c += float3(0.80, 0.86, 0.96) * smoothstep(0.42, 0.62, rf.y) * smoothstep(0.98, 0.80, rf.y) * smoothstep(0.65, 0.30, abs(rf.x + 0.18)) * 0.92;   // a window in the wet
                c += float3(0.20, 0.25, 0.36) * smoothstep(-0.30, -0.95, rf.y) * 0.75;
                c += tint(float3(0.12, 0.15, 0.23)) * pow(1.0 - n.z, 1.5) * 1.3;
                col = over(ink(c, cov(d)), col);
            }
            float sc = uPop * (1.0 + 0.10 * uTouch); float2 q = (p - float2(1.0 * uYaw, 5.4 + 1.6 * uTouch)) / sc; q = rot(q, -uLean * 0.8);
            float ax = abs(q.x), open = 1.0 + 0.35 * uTouch; float2 ep = rot(float2(ax - 2.35, q.y - 0.7), -0.52);
            float ey = max(length(ep - float2(0, -1.15 * open)) - 2.35, length(ep - float2(0, 1.35)) - 2.35 * open * mix(1.0, 0.62, uBlink));
            ey += 0.12 * sin(ep.x * 5.0 + uT * 3.0) * smoothstep(-0.6, 0.2, ey);
            col = over(ink(float3(0.0), cov((ey - 0.3) * sc) * 0.8), col);
            col = over(ink(mix(float3(0.98, 0.86, 0.52), float3(1.0, 0.98, 0.86), smoothstep(-1.0, 0.6, ep.y)), cov(ey * sc)), col);
            float go = sat(uTouch), mw = 3.5 * go, my = -2.55 - 0.045 * q.x * q.x * -1.0;               // held: a crooked grin of small teeth
            float md = max(ax - mw, abs(q.y - my) - 1.05 * go * (1.0 - 0.5 * ax / 3.6));
            if (go > 0.05) {
                col = over(ink(float3(0.20, 0.02, 0.05), cov(md * sc)), col);
                float tu = abs(fract(q.x * 0.72) - 0.5) * 2.0, t2 = abs(fract(q.x * 0.72 + 0.5) - 0.5) * 2.0;
                float te = min((my + 1.05 * go - q.y) - 1.05 * go * tu, (q.y - my + 1.05 * go) - 0.85 * go * t2);
                col = over(ink(float3(0.97, 0.95, 0.86), cov(max(te * 0.6, md + 0.1) * sc)), col);
            }
            return half4(col);
        }
        """;

    /** A sword drawn from its black sheath: the blade is what you have watched. */
    static final String KATANA = """
        float sg(float2 p, float2 a, float2 b, float ra, float rb) { float2 pa = p - a, ba = b - a; float h = sat(dot(pa, ba) / dot(ba, ba)); return length(pa - ba * h) - mix(ra, rb, h); }

        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), md = (l + r) * 0.5, hf = max((r - l) * 0.5, 1.0);
            float so = 2.2, s0 = so * sq((p.x - md) / hf), c0 = so * sq(md / hf), y = p.y - s0 + so * 0.5;                       // the curve of the blade
            float e = max(uTouch, uSpd), cyT = c0 - so * 0.5;
            float g0 = l + 6.0;                                           // the guard; the grip is left of it
            float4 col = ink(float3(0.0), 0.40 * exp(-max(bar(float2(p.x, y + 0.8), l - 7.0, r + 3.0, 1.4), 0.0) * 0.75));
            // blade
            float bl = max(abs(y) - 1.75, max(g0 - p.x, p.x - 1.0)), v = y / 1.75, wx = p.x + uWalk;
            float ham = -0.18 + 0.20 * sin(wx * 0.62) + 0.14 * sin(wx * 1.37 + 1.0) + 0.10 * (noise(float2(wx * 1.6, 2.0)) - 0.5);
            float3 st = mix(float3(0.44, 0.49, 0.56), float3(0.72, 0.77, 0.83), smoothstep(0.95, 0.1, v));
            st = mix(st, float3(0.93, 0.95, 0.97), smoothstep(ham + 0.10, ham - 0.06, v)); st = mix(st, float3(1.0), 0.8 * smoothstep(0.10, 0.0, abs(v - ham)));
            st = mix(st, float3(0.98), smoothstep(0.10, 0.0, abs(v - 0.52)) * 0.6);
            st = mix(st, tint(st), 0.85);
            st *= 0.93 + 0.10 * noise(float2(wx * 0.5, y * 3.0));
            float gp = fract(uT * 0.22) * 1.6 - 0.3, gl = p.x - y * 0.8 - mix(g0, 0.0, gp);              // light sliding down the steel
            st += float3(0.55) * (exp(-gl * gl * 0.10) + 0.5 * exp(-(gl + 7.0) * (gl + 7.0) * 0.5)) * (0.55 + 0.45 * e);
            col = over(ink(float3(0.05, 0.07, 0.10), cov(bl - 0.22) * 0.7), col);
            col = over(ink(st, cov(bl)), col);
            // grip: ray skin under a crossed silk wrap
            float gd = max(abs(y) - 1.95 + 0.12 * sq((p.x - g0 + 8.0) / 8.0), max(p.x - g0, g0 - 15.5 - p.x));
            float2 gu = float2((p.x - g0) * 0.36, y * 0.30); float dm = abs(fract(gu.x + gu.y) - 0.5) + abs(fract(gu.x - gu.y) - 0.5);
            float3 wr = float3(0.80, 0.27, 0.13) * (0.80 + 0.25 * sin((gu.x + (sin(gu.x * 6.28) > 0.0 ? gu.y : -gu.y)) * 40.0) * 0.5 + 0.10 * y);
            float3 rs = float3(0.95, 0.90, 0.78) * (0.85 + 0.3 * h2(floor(p * 2.4 + float2(uWalk, 0) * 2.4)));
            float3 gc = mix(wr, rs, smoothstep(0.70, 0.78, dm)); gc *= mix(1.0, 0.55, smoothstep(0.62, 0.74, dm) * smoothstep(0.86, 0.76, dm));
            col = over(ink(float3(0.08, 0.03, 0.02), cov(gd - 0.25) * 0.8), col); col = over(ink(gc, cov(gd)), col);
            float cp = max(abs(y) - 2.15, abs(p.x - g0 + 15.0) - 1.1); col = over(ink(float3(0.20, 0.21, 0.24) + 0.35 * smoothstep(0.5, 0.0, abs(y - 0.9)), cov(cp - 0.1)), col);
            float hb = max(abs(y) - 1.95, abs(p.x - g0 - 1.6) - 1.2); col = over(ink(mix(float3(0.62, 0.42, 0.12), float3(1.0, 0.86, 0.46), smoothstep(-1.5, 1.2, y)), cov(hb)), col);
            float ts = length(float2((p.x - g0) , max(abs(y) - 3.0, 0.0))) - 0.85; col = over(ink(float3(0.0), 0.5 * smoothstep(1.2, 0.0, ts)), col);
            col = over(ink(float3(0.17, 0.18, 0.21) + float3(0.85, 0.66, 0.30) * smoothstep(0.35, 0.0, abs(ts + 0.30)) * smoothstep(-3.6, 3.6, y), cov(ts)), col);
            // sheath: black lacquer, it slides away to the right; held, it rattles loose
            float2 k = float2(p.x, y - 0.25 * e * sin(uT * 21.0) * uTouch * exp(-p.x * 0.05)); k.y -= uLean * 0.8 * exp(-p.x * 0.04);
            float sh = max(abs(k.y) - 2.55, max(-k.x, k.x - r - 3.0)); sh = smax(sh, length(float2(max(k.x - r - 0.6, 0.0), k.y)) - 2.55, 0.2);
            float lv = k.y / 2.55; float3 la = float3(0.045, 0.045, 0.055) + float3(0.62, 0.66, 0.74) * smoothstep(0.20, 0.0, abs(lv - 0.48)) * (0.75 + 0.25 * noise(float2(wx * 0.12, 1.0))) + float3(0.20, 0.08, 0.06) * smoothstep(-0.35, -1.0, lv);
            float fl = h2(floor(float2(wx, k.y) * 2.2)); la += float3(0.95, 0.72, 0.32) * smoothstep(0.965, 1.0, fl) * 0.7;        // gold dust in the lacquer
            col = over(ink(float3(0.0), 0.45 * smoothstep(2.2, 0.0, -p.x) * cov(bl) * step(p.x, 0.0)), col);
            col = over(ink(float3(0.55, 0.58, 0.64), cov(sh - 0.22) * 0.65), col); col = over(ink(la, cov(sh)), col);
            float mo = max(abs(k.y) - 2.95, abs(k.x - 0.9) - 1.15); mo = smax(mo, mo, 0.1);
            col = over(ink(mix(float3(0.45, 0.29, 0.08), float3(1.0, 0.85, 0.48), smoothstep(-2.4, 1.6, k.y)), cov(mo * uPop)), col);
            // the cord: a knot and a tassel that swings with the pull
            float xk = 7.5, wr2 = max(abs(k.y) - 2.95, abs(abs(k.x - xk) - 1.05) - 0.75), sw = uLean * 2.2 + 0.10 * sin(uT * 2.2) + 0.25 * uTouch * sin(uT * 7.0);
            float show = step(xk + 3.0, r + 3.0);
            float3 cd = float3(0.84, 0.29, 0.14); cd *= 0.82 + 0.24 * sin((p.x + p.y) * 5.0);
            col = over(ink(float3(0.16, 0.04, 0.02), cov(wr2 - 0.25) * show * 0.8), col); col = over(ink(cd, cov(wr2) * show), col);
            float2 tq = rot(p - float2(xk, cyT + 0.6 - 2.4), -sw);
            float lp = min(sg(tq, float2(0, 1.0), float2(0, -3.0), 0.42, 0.42), abs(length((tq - float2(0, 1.6)) / float2(1.7, 1.0)) - 1.0) - 0.34);
            float ta = max(sg(tq, float2(0, -3.4), float2(0, -7.6), 0.85, 1.75), -tq.y - 7.9 - 0.4 * sin(tq.x * 7.0));
            col = over(ink(float3(0.16, 0.04, 0.02), cov(min(lp, ta) - 0.25) * show * 0.8), col);
            col = over(ink(cd, cov(lp) * show), col);
            col = over(ink(float3(1.0, 0.90, 0.76) * (0.78 + 0.22 * sin(tq.x * 8.0 / (1.0 - 0.06 * tq.y))), cov(ta) * show), col);
            col = over(ink(float3(0.95, 0.76, 0.36), cov(max(abs(tq.y + 3.9) - 0.42, abs(tq.x) - 1.05)) * show), col);
            return half4(col);
        }
        """;

    /** Two flat colours: a small reaper walks the bar towards the hourglass that runs out as the reel does. */
    static final String CHASE = """
        float sg(float2 p, float2 a, float2 b, float ra, float rb) { float2 pa = p - a, ba = b - a; float h = sat(dot(pa, ba) / dot(ba, ba)); return length(pa - ba * h) - mix(ra, rb, h); }

        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), done = sat(uWalk / max(r - l, 1.0)), e = max(uSpd, uTouch);
            float3 red = tint(float3(0.80, 0.03, 0.17)), wht = float3(0.98), dk = float3(0.06, 0.05, 0.07);
            float d = bar(p, l, r, 1.9); d = max(d, -100.0);
            float4 col = ink(float3(0.0), 0.38 * exp(-max(d, 0.0) * 0.6));
            col = over(ink(mix(red, wht, step(0.0, p.x)), cov(d)), col);
            // hourglass, standing on the end of the bar
            float shk = smoothstep(0.86, 1.0, done) * sin(uT * 38.0) * 0.10;
            float2 h = rot(p - float2(r - 5.0, 1.9), shk) - float2(0, 6.6), a = float2(abs(h.x), abs(h.y));
            float wd = 0.62 + 3.0 * smoothstep(0.0, 4.4, a.y) , gl = max(a.x - wd, a.y - 5.2) * 0.8, fr = max(a.x - 4.6, abs(a.y - 5.7) - 0.85);
            float near = smoothstep(4.0, 14.0, r - 5.0);
            float o = min(gl, fr);
            col = over(ink(float3(0.0), 0.34 * exp(-max(o, 0.0) * 0.8)), col);
            float inn = max(a.x - wd + 0.75, a.y - 4.7) * 0.8;
            float top = max(inn, max(-h.y, h.y - 4.7 * (1.0 - done) - 0.5 * (0.5 - a.x * 0.3))), bot = max(inn, max(h.y, h.y + 4.7 - 4.6 * sqrt(done) + a.x * 0.55));
            float fall = max(abs(h.x) - 0.22, abs(h.y + 2.4) - 2.4);
            col = over(ink(wht, cov(gl)), col); col = over(ink(dk, cov(inn)), col);
            col = over(ink(red, max(max(cov(top), cov(bot)), cov(fall) * step(done, 0.985) * step(0.3, fract(h.y * 0.45 + uT * 3.0)))), col);
            col = over(ink(wht, cov(fr)), col);
            // the reaper
            float st = uStep * 0.62, bob = 0.45 * abs(sin(st)) * uPlay, sc = 1.12 * uPop * (1.0 + 0.14 * uTouch), yw = max(abs(uYaw), 0.14) * (uYaw < 0.0 ? -1.0 : 1.0);
            float2 q = (p - float2(-3.2, 1.7)) / sc; q.x /= yw; q.y -= bob * step(1.0, q.y);
            q = rot(q, -(uLean * yw) * 0.7); float ln = 0.10 * q.y * (1.0 + 1.6 * uSpd);
            float2 b = float2(q.x - ln, q.y);
            float rob = max(abs(b.x + 0.25) - mix(4.0, 1.7, sat(b.y / 10.5)), max(-b.y, b.y - 11.5));                     // robe, with a ragged hem blowing back
            rob = max(rob, -(b.y - 0.55 - 0.55 * sin(b.x * 2.3 + uT * 6.0)));
            rob = smin(rob, sg(b, float2(-3.2, 0.9), float2(-6.0 - 2.6 * e, 0.7 + 0.8 * sin(uT * 5.0)), 1.1, 0.15), 1.6);
            float hood = smin(length((b - float2(0.5, 12.6)) / float2(1.0, 1.06)) - 2.9, sg(b, float2(-0.6, 14.2), float2(-3.0, 15.6 - 0.8 * uSpd), 1.7, 0.2), 0.9);
            float fg = min(smin(rob, hood, 1.4), sg(b, float2(0.0, 9.6), float2(4.6, 7.8), 1.6, 1.0));
            float sg1 = sin(uT * 2.4), cut = uTouch * (0.5 + 0.5 * sin(uT * 11.0));                    // idle: it sways. held: it swings
            float2 s = rot(b - float2(4.7, 7.8), 0.10 * sg1 + 0.55 * uTouch + 0.75 * cut - 0.12);
            float pole = sg(s, float2(-0.8, -7.0), float2(1.0, 10.6), 0.42, 0.42);
            float2 bc = s - float2(2.6, 5.4); float bld = max(length(bc) - 5.9, -(length(bc - float2(-0.6, -1.9)) - 5.9)); bld = max(bld, -s.x + 0.5); bld = max(bld, -s.y + 6.0);
            float al = min(fg, min(pole, bld));
            col = over(ink(dk, cov((al - 0.62) * sc)), col);
            col = over(ink(red, cov(al * sc)), col);
            float fa = length((b - float2(1.35, 12.2)) / float2(0.86, 1.0)) - 1.95;
            col = over(ink(dk, cov(max(fa, hood + 0.5) * sc)), col);
            float2 ep = b - float2(1.75, 12.35); float ey = length(float2(abs(ep.x) - 0.72, ep.y) / float2(1.0, mix(1.0 + 0.4 * uTouch, 0.15, uBlink))) - 0.36;
            col = over(ink(wht, cov(ey * sc)), col);
            col = over(ink(dk, cov(sg(b, float2(0.6, 9.0), float2(3.4, 7.6), 0.12, 0.12) * sc) * 0.6), col);
            return half4(col);
        }
        """;

    /** A soft label with the percentage. Hold it and a second one is pulled out of it like dough. SeekBarGpu draws the numbers. */
    static final String STRETCH = """
        float chip(float2 p, float2 c, float2 h, float k) { float2 q = abs(p - c) - h + k; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - k; }
        float blob(float2 p, float2 c, float tilt, float s) {            // a chip with a soft, uneven outline
            float2 q = rot(p - c, -tilt) / s;
            float d = smin(chip(q, float2(-1.8, 0.2), float2(5.6, 4.3), 3.2), chip(q, float2(2.1, -0.25), float2(5.4, 4.2), 3.0), 1.5);
            return d * s;
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), t = sat(uTouch), far = abs(uFrom), dir = uFrom > 0.0 ? 1.0 : -1.0;
            float3 acc = tint(float3(0.93, 0.24, 0.42));
            float4 col = rail(p, 0.75);
            float d = bar(p, l, min(uFrom, 0.0), 0.95);
            col = over(ink(tint(float3(1.0)), cov(d)), col);
            float tl = -0.10 - uLean * 1.1 + 0.03 * sin(uT * 1.6), s1 = uPop * 1.26, s2 = uPop * 1.26 * (1.0 + 0.22 * uTouch);
            float2 c0 = float2(uFrom, 0.0), c1 = float2(0.0, 0.0);
            float a = blob(p, c0, -0.10, s1), b = blob(p, c1, tl, s2);
            // the strand between them: fat at both ends, thinning as it is pulled
            float h = sat((p.x - min(uFrom, 0.0)) / max(far, 0.01)), thin = 3.4 / (1.0 + 0.055 * far), sag = -1.6 * 4.0 * h * (1.0 - h) * sat(far / 60.0) * (1.0 - uSpd);
            float br = max(abs(p.y - sag) - mix(thin, 3.6, sq(2.0 * h - 1.0) * sq(2.0 * h - 1.0)) , max(min(uFrom, 0.0) - p.x, p.x - max(uFrom, 0.0)));
            float w = step(1.0, far) * t;
            float goo = w > 0.0 ? smin(b, br, 2.4) : b;
            col = over(ink(float3(0.0), 0.36 * exp(-max(min(goo, a) + 0.0, 0.0) * 0.55)), col);
            col = over(ink(acc, cov(goo) * smoothstep(0.02, 0.18, t)), col);
            float2 e = float2(0.4, 0); float gy = blob(p + e.yx, c1, tl, s2) - b;
            float3 hi = acc + 0.30 * smoothstep(-2.6, -0.4, b) * sat(gy * 2.2) - 0.16 * smoothstep(-2.6, -0.2, b) * sat(-gy * 2.2);
            col = over(ink(hi, cov(b) * smoothstep(0.02, 0.18, t)), col);
            float3 paper = float3(1.0) - 0.10 * smoothstep(-2.0, 0.0, a) * sat((c0.y - p.y) * 0.3);
            col = over(ink(paper, cov(a) * mix(1.0, sat((far - 12.0) / 5.0), smoothstep(0.02, 0.18, t))), col);
            return half4(col);
        }
        """;

    /** A charging capsule on a black pill, throwing its light on the way ahead. SeekBarGpu draws the numbers. */
    static final String CHARGE = """
        float cp(float2 p, float2 h) { float2 q = abs(p) - h + h.y; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - h.y; }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), e = max(uTouch, uSpd);
            float3 red = tint(float3(1.0, 0.22, 0.17));
            float pill = bar(p, l - 8.0, r + 13.0, 8.6 + 0.6 * uTouch);
            float4 col = ink(float3(0.0), 0.30 * exp(-max(pill + 0.0, 0.0) * 0.5));
            col = over(ink(float3(0.035, 0.035, 0.045), cov(pill)), col);
            col = over(ink(float3(1.0), 0.16 * smoothstep(0.35, 0.0, abs(pill + 0.3)) * smoothstep(-6.0, 7.0, p.y)), col);
            float w = 1.25, d0 = bar(p, l, r, w), d1 = bar(p, l, 0.0, w);
            col = over(ink(float3(0.23, 0.23, 0.26), cov(d0)), col);
            // light thrown forward from the capsule: strongest on the groove, soft on the pill
            float dir = uYaw < 0.0 ? -1.0 : 1.0, fx = p.x * dir - 9.0, br = 0.82 + 0.18 * sin(uT * 2.4), rch = 0.052 - 0.022 * sat(e);
            float gl = exp(-max(fx, 0.0) * rch - max(-fx, 0.0) * 0.28) * exp(-p.y * p.y / (5.0 + 0.30 * max(fx, 0.0) + 8.0 * exp(-abs(fx) * 0.2)));
            col.rgb += red * gl * br * (0.50 + 0.35 * cov(d0) + 0.25 * e) * cov(pill); col.rgb = min(col.rgb, float3(col.a));
            // charge running up to the capsule
            float fl = fract((p.x) / 34.0 - uT * 0.55), pu = exp(-sq((fl - 0.5) * 9.0));
            col = over(ink(mix(red * 0.92, red + 0.30, pu * uPlay * 0.7), cov(d1)), col);
            float sc = uPop * (1.0 + 0.16 * uTouch), sq1 = 1.0 + 0.10 * uSpd; float2 q = p / sc / float2(sq1, 1.0 / sq1);
            float b = cp(q, float2(12.0, 5.4)) * sc;
            col = over(ink(float3(0.0), 0.35 * cov(b - 0.7)), col);
            float3 c = red * (0.94 + 0.05 * q.y) + 0.22 * smoothstep(0.45, 0.0, abs(b + 0.35)) * smoothstep(0.0, 4.0, q.y);
            col = over(ink(c, cov(b)), col);
            float2 z = (q - float2(-6.6, 0.0)) * 0.70; z.x -= z.y * 0.26;                              // the bolt
            float up = max(max(-z.y - 0.45, z.y - 2.7), max(z.x - 0.62 + 0.10 * z.y, -z.x - 1.25 + 0.38 * z.y)), dn = max(max(z.y - 0.45, -z.y - 2.7), max(-z.x - 0.62 - 0.10 * z.y, z.x - 1.25 - 0.38 * z.y));
            col = over(ink(mix(float3(1.0, 0.80, 0.76), float3(1.0), 0.5 + 0.5 * sin(uT * 6.0) * e), cov(min(up, dn) * sc)), col);
            return half4(col);
        }
        """;
}
