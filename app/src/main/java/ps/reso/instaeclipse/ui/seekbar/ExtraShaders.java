package ps.reso.instaeclipse.ui.seekbar;

/**
 * The newer Characters designs as GPU shaders, on top of {@link SeekBarShaders#LIB}: the country
 * flags (a small flag on a pole riding the playhead, the played part a ribbon in its colours), the
 * ninja and the sea friend, and the 3D heart the like animations throw.
 *
 * Flags are one program each: {@link #FLAG_LIB} + the country's {@code flag(uv)} and {@code band(x, v)}
 * + {@link #FLAG}. Same space as the other designs: 1 unit = {@code uU} px, x = 0 at the playhead,
 * y = 0 on the track, y up, premultiplied output.
 */
final class ExtraShaders {

    private ExtraShaders() {}

    /** Helpers for the flag patterns: a star and the stripes. */
    static final String FLAG_LIB = """
        float starD(float2 p, float r, float n, float m) {
            float an = 3.14159265 / n, en = 3.14159265 / m;
            float2 acs = float2(cos(an), sin(an)), ecs = float2(cos(en), sin(en));
            float bn = mod(atan(p.x, p.y), 2.0 * an) - an;
            p = length(p) * float2(cos(bn), abs(sin(bn)));
            p -= r * acs;
            p += ecs * clamp(-dot(p, ecs), 0.0, r * acs.y / ecs.y);
            return length(p) * sign(p.x);
        }
        float3 stripes3(float v, float3 a, float3 b, float3 c) { return v < 0.3333 ? a : (v < 0.6667 ? b : c); }
        float3 rgb(float r, float g, float b) { return float3(r, g, b) / 255.0; }
        """;

    static final String JORDAN = """
        const float MIRROR = 0.0;
        float3 flag(float2 uv) {
            float3 c = stripes3(uv.y, rgb(20, 20, 22), rgb(250, 250, 248), rgb(0, 122, 61));
            if (uv.x < 0.5 * (1.0 - abs(uv.y - 0.5) * 2.0)) {
                c = rgb(206, 17, 38);
                if (starD(float2(uv.x * 1.9 - 0.30, uv.y - 0.5), 0.10, 7.0, 3.0) < 0.0) c = rgb(250, 250, 248);
            }
            return c;
        }
        float3 band(float x, float v) { return stripes3(v, rgb(20, 20, 22), rgb(250, 250, 248), rgb(0, 122, 61)); }
        """;

    static final String PALESTINE = """
        const float MIRROR = 0.0;
        float3 flag(float2 uv) {
            float3 c = stripes3(uv.y, rgb(20, 20, 22), rgb(250, 250, 248), rgb(0, 150, 57));
            if (uv.x < 0.36 * (1.0 - abs(uv.y - 0.5) * 2.0)) c = rgb(228, 49, 43);
            return c;
        }
        float3 band(float x, float v) { return stripes3(v, rgb(20, 20, 22), rgb(250, 250, 248), rgb(0, 150, 57)); }
        """;

    static final String FRANCE = """
        const float MIRROR = 1.0;           // always reads blue, white, red from the left
        float3 flag(float2 uv) { return stripes3(uv.x, rgb(0, 62, 160), rgb(250, 250, 248), rgb(232, 46, 52)); }
        float3 band(float x, float v) { return stripes3(fract(x / 18.0), rgb(0, 62, 160), rgb(250, 250, 248), rgb(232, 46, 52)); }
        """;

    static final String UK = """
        const float MIRROR = 0.0;
        float3 flag(float2 uv) {
            float2 q = float2(uv.x * 60.0, uv.y * 30.0) - float2(30.0, 15.0);
            float3 blue = rgb(1, 33, 105), white = rgb(250, 250, 248), red = rgb(200, 16, 46);
            float3 c = blue;
            float d1 = (q.x - 2.0 * q.y) / 2.236, d2 = (q.x + 2.0 * q.y) / 2.236;
            if (min(abs(d1), abs(d2)) < 3.0) c = white;
            // the red of the saltire sits on the clockwise side in each quarter
            float s = sign(q.x) * sign(q.y);
            if (abs(d1 - 1.0 * s * sign(q.x)) < 1.0 && s > 0.0 || abs(d2 + 1.0 * sign(q.x)) < 1.0 && s < 0.0) c = red;
            if (min(abs(q.x), abs(q.y)) < 5.0) c = white;
            if (min(abs(q.x), abs(q.y)) < 3.0) c = red;
            return c;
        }
        float3 band(float x, float v) {
            float d = abs(v - 0.5);
            return d < 0.12 ? rgb(200, 16, 46) : (d < 0.22 ? rgb(250, 250, 248) : rgb(1, 33, 105));
        }
        """;

    static final String ENGLAND = """
        const float MIRROR = 0.0;
        float3 flag(float2 uv) {
            float2 q = float2((uv.x - 0.5) * 1.9, uv.y - 0.5);
            return min(abs(q.x), abs(q.y)) < 0.105 ? rgb(206, 17, 36) : rgb(250, 250, 248);
        }
        float3 band(float x, float v) { return abs(v - 0.5) < 0.17 ? rgb(206, 17, 36) : rgb(250, 250, 248); }
        """;

    static final String RUSSIA = """
        const float MIRROR = 0.0;
        float3 flag(float2 uv) { return stripes3(uv.y, rgb(250, 250, 248), rgb(0, 57, 166), rgb(213, 43, 30)); }
        float3 band(float x, float v) { return stripes3(v, rgb(250, 250, 248), rgb(0, 57, 166), rgb(213, 43, 30)); }
        """;

    static final String INDIA = """
        const float MIRROR = 0.0;
        float3 flag(float2 uv) {
            float3 c = stripes3(uv.y, rgb(255, 153, 51), rgb(250, 250, 248), rgb(19, 136, 8));
            float2 q = float2((uv.x - 0.5) * 1.9, uv.y - 0.5);
            float r = length(q), a = atan(q.y, q.x);
            float spoke = abs(fract(a * 24.0 / 6.2831853) - 0.5) * r * 6.2831853 / 24.0;
            bool wheel = abs(r - 0.112) < 0.014 || r < 0.024 || r < 0.11 && spoke < 0.0065 + 0.02 * (0.11 - r);
            if (wheel) c = rgb(0, 0, 128);
            return c;
        }
        float3 band(float x, float v) { return stripes3(v, rgb(255, 153, 51), rgb(250, 250, 248), rgb(19, 136, 8)); }
        """;

    /**
     * A flag on a pole at the playhead: the cloth waves with lit folds and a sheen on the crests,
     * faster in the wind of a scrub and when held; the pole has a polished gold finial.
     */
    static final String FLAG = """
        const float PH = 19.0, FL = 17.0, FH = 9.0;
        float fold(float s) {                                     // depth of the cloth s units from the pole
            float w = 5.0 + 3.5 * uTouch + 3.0 * uSpd, a = (0.15 + 0.95 * s / FL) * (1.0 + 0.35 * uSpd + 0.25 * uTouch);
            return a * (sin(s * 0.46 - uT * w) + 0.38 * sin(s * 1.05 - uT * w * 1.63 + 1.7));
        }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr();
            float4 col = rail(p, 1.4);
            // the played part: a ribbon in the flag's colours, lit from above
            float d = bar(p, l, 0.0, 1.8), v = sat(0.5 - p.y / 3.6);
            float3 bc = band(p.x - l, v) * (0.80 + 0.28 * smoothstep(1.0, 0.0, v)) + 0.20 * smoothstep(0.16, 0.0, abs(v - 0.18));
            col = over(ink(float3(0.0), 0.30 * exp(-max(bar(p + float2(0.0, 0.9), l, 0.0, 1.8), 0.0) * 0.9)), col);
            col = over(ink(bc, cov(d)), col);
            // the flag itself turns like a card when the playhead changes direction
            float lift = 1.6 * uTouch + 0.25 * sin(uT * 2.3);
            float2 q = p / uPop; q.y -= lift;
            float yw = clamp(abs(uYaw), 0.18, 1.0);
            q.x = q.x / yw * sign(uYaw + 0.0001);
            q = rot(q, -uLean * 0.5);
            col = over(ink(float3(0.0), 0.34 * exp(-sq(p.x / 2.6) - sq((p.y - 0.2) / 0.7))), col);
            float s = -q.x, top = PH - 0.4;
            float z = fold(clamp(s, 0.0, FL)), dz = (fold(clamp(s, 0.0, FL) + 0.05) - fold(clamp(s, 0.0, FL) - 0.05)) * 10.0;
            float droop = 0.9 * sq(s / FL) * (1.0 - 0.6 * uSpd - 0.4 * uTouch);
            float fv = (top + 0.32 * z - droop - q.y) / FH;
            float dd = max(max(-s, s - FL - 0.25 * sin(fv * 6.0 + uT * 4.0)), max(-fv, fv - 1.0) * FH);
            if (dd < 2.0 / uU) {
                float3 n = normalize(float3(dz * 0.9, -0.15, 1.0));
                float3 key = normalize(float3(-0.42, 0.72, 0.55)), hv = normalize(key + float3(0, 0, 1));
                float dif = sat(dot(n, key)), sp = pow(sat(dot(n, hv)), 24.0);
                float fu = sat(s / FL); if (MIRROR > 0.5 && uYaw > 0.0) fu = 1.0 - fu;
                float3 alb = flag(float2(fu, sat(fv)));
                float3 cc = alb * (0.42 + 0.78 * dif) * (0.90 + 0.10 * z / 1.2) + 0.22 * sp + 0.05;
                cc *= 1.0 - 0.18 * smoothstep(0.82, 1.0, fv);           // the lower hem in its own shade
                cc = mix(cc, cc * 0.55, smoothstep(0.6, 0.0, s) * 0.5);  // tucked into the pole
                col = over(ink(float3(0.0), 0.22 * exp(-max(max(max(-s, s - FL), max(-fv - 0.05, fv - 1.15) * FH), 0.0) * 1.2) * step(0.0, s)), col);
                col = over(ink(sqrt(sat3(cc * cc)), cov(dd)), col);
            }
            // the pole: brushed metal, and a gold ball on top
            float pd = max(abs(q.x) - 0.48, max(-q.y - 0.2, q.y - PH));
            float nx = sat(q.x / 0.48 * 0.5 + 0.5);
            float3 pc = mix(float3(0.92, 0.93, 0.95), float3(0.38, 0.40, 0.45), smoothstep(0.15, 1.0, nx)) + 0.5 * exp(-sq((nx - 0.28) * 7.0));
            col = over(ink(sat3(pc), cov(pd)), col);
            float2 b = (q - float2(0.0, PH + 0.75)) / 1.05;
            float bd = (length(b) - 1.0) * 1.05;
            if (bd < 1.0) {
                float3 n = float3(b, sqrt(sat(1.0 - dot(b, b))));
                float3 key = normalize(float3(-0.42, 0.72, 0.55));
                float3 g = float3(0.95, 0.72, 0.25) * (0.30 + 0.85 * sat(dot(n, key))) + 0.9 * pow(sat(dot(n, normalize(key + float3(0, 0, 1)))), 40.0);
                g += float3(0.45, 0.30, 0.10) * pow(1.0 - n.z, 2.0) * sat(-n.y + 0.3);
                col = over(ink(sat3(g), cov(bd)), col);
            }
            return half4(col);
        }
        """;

    /**
     * Our own little ninja: a round hood with an eye slit, a plain metal headband plate, a red scarf
     * whose tails fly behind, and a quick run. Held, it drops into a crouch.
     */
    static final String NINJA = """
        float3 hc() { return float3(0.6, 13.2 - 2.0 * uTouch, 0.0); }
        float map(float3 p, float id) {
            float az = abs(p.z), ph = uStep * 0.85, cr = uTouch;
            float3 h = hc();
            float b = length(p - h) - 4.7;                                                     // hood
            b = smin(b, ell(p - float3(0.0, 6.9 - 1.8 * cr, 0), float3(3.0, 3.3 - 0.5 * cr, 2.6)), 1.2);   // body
            float band = max(abs(length(p - h) - 4.75) - 0.32, abs(p.y - h.y - 0.9 + 0.12 * (p.x - h.x)) - 0.85);
            b = min(b, band);
            float3 nk = float3(0.2, 9.9 - 1.9 * cr, 0);
            b = smin(b, max(abs(length(p.xz - nk.xz) - 2.9) - 0.75, abs(p.y - nk.y) - 0.75), 0.5);  // scarf round the neck
            // scarf tails: they stream behind and flutter, more in the wind of a scrub
            float fl = 0.6 + 1.2 * uSpd;
            for (int i = 0; i < 2; i++) {
                float k = float(i), sz = (k - 0.5) * 1.4;
                float3 a = nk + float3(-2.6, -0.2, sz);
                float3 m = a + float3(-3.4, 0.4 * fl * sin(uT * 11.0 + k * 2.0) - 1.4 * (1.0 - uSpd), sz * 0.6);
                float3 e = m + float3(-3.2, 0.9 * fl * sin(uT * 11.0 - 1.3 + k * 2.0) - 1.6 * (1.0 - uSpd), sz * 0.4);
                b = min(b, min(cap(p, a, m, 0.62, 0.55), cap(p, m, e, 0.55, 0.32)));
            }
            // legs and arms in a run; a crouch when held
            float3 q = float3(p.xy, az);
            float s = sin(ph) * (1.0 - cr), c = cos(ph);
            float fx = (p.z > 0.0 ? s : -s) * 2.3, fy = max(0.0, (p.z > 0.0 ? c : -c)) * 1.1 * (1.0 - cr);
            float3 hip = float3(0.0, 4.4 - 1.8 * cr, 1.15), ft = float3(fx + 0.6 * cr, 0.75 + fy, 1.45 + 0.9 * cr);
            b = smin(b, cap(q, hip, ft, 1.05, 0.95), 0.6);
            b = smin(b, ell(q - ft - float3(0.55, -0.15, 0), float3(1.35, 0.65, 0.9)), 0.4);
            float sw = (p.z > 0.0 ? -s : s);
            float3 sh = float3(0.5, 8.3 - 1.9 * cr, 2.4), hd = mix(float3(-0.6 * sw * 2.0, 5.9, 3.0), float3(-3.8, 7.4, 2.8), uSpd);
            hd = mix(hd, float3(2.6, 6.6 - 1.4, 3.1), cr);
            b = smin(b, cap(q, sh, hd - float3(0, 1.9 * cr * (1.0 - cr), 0), 0.85, 0.75), 0.5);
            return b;
        }
        float4 mat(float3 p, float id) {
            float3 h = hc(), e = p - h;
            float3 suit = float3(0.16, 0.19, 0.31);
            float band = abs(e.y - 0.9 + 0.12 * e.x);
            if (length(e) < 5.25 && length(e) > 4.5 && band < 0.9) {
                if (e.x > 3.0 && abs(e.z) < 2.0) return float4(0.80, 0.84, 0.90, 1.0);         // the plate, plain metal
                return float4(0.34, 0.38, 0.48, 0.35);
            }
            if (length(e) < 4.95) {
                // the eye slit, two eyes looking ahead
                float slit = abs(e.y + 0.55) - 1.45;
                if (slit < 0.0 && e.x > 1.6) {
                    float3 skin = float3(0.98, 0.79, 0.64);
                    float2 ey = float2(e.y + 0.5, abs(e.z) - 1.75);
                    float ed = length(ey / float2(max(1.0 - uBlink, 0.12) * 1.05, 0.72)) - 1.0;
                    if (ed < 0.0 && e.x > 2.8) {
                        float3 c = float3(0.08, 0.07, 0.10);
                        c = mix(c, float3(1.0), smoothstep(0.32, 0.2, length(ey - float2(0.35, -0.1))));
                        return float4(c, 1.0);
                    }
                    return float4(skin, 0.25);
                }
                return float4(suit * (1.0 + 0.10 * e.y / 4.7), 0.30);
            }
            float3 nk = float3(0.2, 9.9 - 1.9 * uTouch, 0);
            if (p.y > nk.y - 1.0 && p.y < nk.y + 1.4 && length(p.xz - nk.xz) > 2.0 || p.x < nk.x - 2.4 && p.y > 5.5) return float4(0.86, 0.14, 0.17, 0.30);  // scarf
            if (abs(p.y - (5.3 - 1.8 * uTouch)) < 0.55 && length(p.xz) < 3.6) return float4(0.86, 0.14, 0.17, 0.30);            // sash
            if (p.y < 1.6) return float4(0.55, 0.58, 0.64, 0.25);                                                                 // foot wraps
            return float4(suit, 0.30);
        }
        //@studio
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl();
            float4 col = rail(p, 1.4);
            // the path behind: slate with a red edge, and speed lines when it dashes
            float d = bar(p, l, 0.0, 1.8), v = p.y / 1.8;
            float3 pc = tint(float3(0.20, 0.23, 0.33)) * (0.85 + 0.25 * v) + float3(0.55, 0.06, 0.08) * smoothstep(0.35, 0.0, abs(v + 0.62));
            col = over(ink(pc + 0.18 * smoothstep(0.2, 0.0, abs(v - 0.5)), cov(d)), col);
            for (int i = 0; i < 4; i++) {
                float k = float(i), y = 5.0 + 3.2 * k + 0.8 * h1(k), len = 6.0 + 5.0 * h1(k + 3.0);
                float x = -6.0 - fract(uT * 2.2 + h1(k + 7.0)) * 22.0;
                float sd = bar(p - float2(x, y), 0.0, len, 0.22);
                col = over(ink(float3(1.0), cov(sd) * 0.55 * max(uSpd, 0.0) * smoothstep(-28.0, -12.0, x)), col);
            }
            float bob = abs(sin(uStep * 0.85)) * 0.9 * uPlay * (1.0 - uTouch);
            col = over(ink(float3(0.0), 0.40 * exp(-sq(p.x / 4.2) - sq((p.y - 0.5) / 0.9))), col);
            float sc = uPop;
            float2 q = p / sc - float2(0.0, 0.3 + bob);
            float3x3 R = pose(-0.38 - (1.0 - uYaw) * 1.1, 0.16, uLean - 0.22 * uSpd);
            col = over(model(q - float2(-1.0, 8.6), R, float3(-1.0, 8.6, 0), 14.0, 0.0, float3(0.35, 0.30, 0.45)), col);
            return half4(col);
        }
        """;

    /**
     * A cheerful octopus of our own: coral, big glossy eyes, eight tentacles that ripple as it
     * swims over a strip of sea and puffs bubbles. Held, it squishes.
     */
    static final String SEA = """
        float map(float3 p, float id) {
            float b = ell(p - float3(0.0, 9.6, 0), float3(5.3, 5.6, 5.0));
            b = smin(b, ell(p - float3(-1.3, 12.6, 0), float3(4.1, 3.8, 3.9)), 2.0);
            // the eyes bulge a little
            float3 q = float3(p.xy, abs(p.z));
            b = smin(b, length(q - float3(3.9, 9.9, 1.9)) - 1.55, 0.6);
            // eight tentacles from one, by turning space around the body
            float an = atan(p.z, p.x), sec = 0.7853982, k = floor(an / sec + 0.5);
            float la = an - k * sec, r = length(p.xz);
            float3 t = float3(r * cos(la), p.y, r * sin(la));
            float w = sin(uT * 4.0 + k * 1.9 + r * 0.9) * (0.5 + 0.5 * uSpd) - 1.2 * uTouch * smoothstep(3.0, 6.0, r);
            float3 a = float3(2.2, 5.4, 0), m = float3(5.0, 2.2 + w * 0.5, 0), e = float3(6.6, 1.6 + w, 0);
            float tc = smin(cap(t, a, m, 1.55, 0.95), cap(t, m, e, 0.95, 0.40), 0.6);   // never nest smin in smin
            b = smin(b, tc, 1.4);
            return b;
        }
        float4 mat(float3 p, float id) {
            float3 q = float3(p.xy, abs(p.z));
            float3 eo = q - float3(3.9, 9.9, 1.9);
            if (length(eo) < 1.75 && eo.x > 0.2) {
                if (uBlink > 0.5) return float4(1.0, 0.50, 0.44, 0.4);
                float2 f = float2(eo.y, eo.z);
                float3 c = float3(0.07, 0.06, 0.12);
                c = mix(c, float3(1.0), smoothstep(0.42, 0.28, length(f - float2(0.55, -0.25))));
                c = mix(c, float3(0.85, 0.9, 1.0), smoothstep(0.22, 0.12, length(f - float2(-0.5, 0.35))));
                return float4(c, 1.0);
            }
            float3 c = mix(float3(0.97, 0.30, 0.30), float3(1.0, 0.50, 0.42), smoothstep(3.0, 13.0, p.y));
            // freckles on the top, a lighter belly, a smile and rosy cheeks
            c *= 0.93 + 0.12 * smoothstep(0.55, 0.75, noise(p.xy * 0.9 + p.z * 0.7));
            if (p.y < 5.6) c = mix(c, float3(1.0, 0.78, 0.70), 0.45 * smoothstep(0.0, -1.0, p.y - 3.0 - 0.2 * length(p.xz)));
            float2 m = float2(p.z, p.y - 7.2);
            if (p.x > 3.5 && abs(length(m - float2(0.0, 1.0)) - 1.1) < 0.20 && m.y < 0.6) c = float3(0.35, 0.08, 0.10);
            if (p.x > 3.0) c = mix(c, float3(1.0, 0.45, 0.55), 0.55 * smoothstep(1.2, 0.3, length(float2(abs(p.z) - 3.3, p.y - 8.0))));
            return float4(c, 0.55);
        }
        //@studio
        float surf(float x) { return 0.35 * sin(x * 0.45 - uT * 2.0) + 0.22 * sin(x * 1.0 + uT * 1.6); }
        half4 main(float2 fc) {
            float2 p = float2(fc.x - uO.x, uO.y - fc.y) / uU;
            float l = xl(), r = xr(), s = surf(p.x), dep = s - p.y;
            float2 bp = p; bp.y += 2.0 - s * 0.5;
            float d = max(bar(bp, l, r, 2.6 + abs(s) * 0.4), p.y - s);
            float played = sat(0.5 - p.x * 0.35);
            float ca = pow(1.0 - abs(sin(p.x * 0.5 + sin(p.y * 1.3 + uT * 1.2) * 1.1 + uT * 0.6)), 3.0);
            float3 deep = mix(float3(0.04, 0.22, 0.42), float3(0.10, 0.62, 0.70), exp(-dep * 0.45)) + float3(0.25, 0.4, 0.4) * ca * 0.22;
            float4 col = ink(float3(0.0), 0.24 * exp(-max(d, 0.0) * 0.8) * (1.0 - cov(d)));
            col = over(ink(mix(float3(0.78, 0.92, 1.0), tint(deep), played), cov(d) * mix(0.26, 0.93, played)), col);
            col = over(ink(float3(0.92, 1.0, 1.0), smoothstep(0.55, 0.0, abs(dep - 0.3)) * step(l + 1.0, p.x) * step(p.x, r - 1.0) * mix(0.45, 0.95, played)), col);
            float bob = 0.9 * sin(uT * 2.4) + 0.5 * uPlay * sin(uStep * 0.6);
            float2 q = p - float2(0.0, 0.4 + bob);
            q /= uPop * float2(1.0 + 0.20 * uTouch, 1.0 - 0.22 * uTouch);
            float3x3 R = pose(-0.55 - (1.0 - uYaw) * 1.0, 0.18, uLean * 0.8 + 0.08 * sin(uT * 2.4));
            float4 oc = model(q - float2(0.0, 8.0), R, float3(0.0, 8.0, 0), 11.5, 0.0, float3(0.15, 0.55, 0.65));
            float under = smoothstep(-0.1, 0.6, dep);
            oc.rgb = mix(oc.rgb, oc.a * float3(0.30, 0.62, 0.72), under * 0.6);
            col = over(oc, col);
            for (int i = 0; i < 7; i++) {                          // bubbles, more when it scurries
                float k = float(i), ph = fract(uT * (0.35 + 0.25 * h1(k)) + h1(k + 4.0));
                float2 c = float2(-3.0 - 9.0 * h1(k + 1.0) + 1.2 * sin(uT * 3.0 + k * 2.0), 4.0 + ph * 18.0);
                float rr = (0.45 + 0.75 * h1(k + 2.0)) * (0.6 + 0.4 * ph);
                float bd = length(p - c) - rr;
                float a = smoothstep(1.0, 0.75, ph) * smoothstep(0.0, 0.08, ph) * (0.55 + 0.45 * max(uSpd, uTouch));
                float rim = smoothstep(0.35, 0.0, abs(bd + 0.12)) * 0.75 + smoothstep(0.3, 0.0, length(p - c + rr * float2(0.35, -0.35)) - rr * 0.15);
                col = over(ink(float3(0.9, 1.0, 1.0), rim * cov(bd) * a), col);
            }
            return half4(col);
        }
        """;

    // ---- the 3D heart thrown by the like animations ---------------------------------------------

    /**
     * A glossy, pillow-shaped heart lit like the characters (key light top left, a window highlight,
     * a rim and a soft drop shadow). Needs {@code float3 pat(float2 uv, float3 base)} (uv 0..1 across
     * the heart, y down) in front of it for its surface.
     */
    static final String HEART_UNIFORMS = """
        uniform float2 uC;      // centre, px
        uniform float uS;       // px per heart unit (the heart is about 1.2 units wide)
        uniform float uR;       // tilt, radians
        uniform float uA;       // opacity
        uniform float2 uSq;     // squash and stretch
        uniform float4 uCol;    // base colour, and 1 for see-through glass
        float sat(float x) { return clamp(x, 0.0, 1.0); }
        float3 sat3(float3 x) { return clamp(x, 0.0, 1.0); }
        float sq(float x) { return x * x; }
        float2 rot(float2 p, float a) { float c = cos(a), s = sin(a); return float2(c * p.x - s * p.y, s * p.x + c * p.y); }
        """;

    static final String HEART = """
        float heart2(float2 p) {
            p.x = abs(p.x); p.y += 0.5;
            if (p.y + p.x > 1.0) return length(p - float2(0.25, 0.75)) - 0.3536;
            float2 a = p - float2(0, 1); float m = max(p.x + p.y, 0.0) * 0.5; float2 b = p - m;
            return sqrt(min(dot(a, a), dot(b, b))) * sign(p.x - p.y);
        }
        float hgt(float2 p) { float x = min(-heart2(p), 0.36); return x <= 0.0 ? 0.0 : sqrt(x * (0.72 - x)); }
        half4 main(float2 fc) {
            float2 p = (fc - uC) / uS; p.y = -p.y; p = rot(p, uR); p /= uSq;
            float d = heart2(p), px = 1.0 / (uS * min(uSq.x, uSq.y));
            float sd = heart2(p - float2(0.03, -0.08));
            float4 col = float4(0.0, 0.0, 0.0, 0.30 * exp(-max(sd + 0.03, 0.0) * 8.0));
            if (d < px) {
                float e = 0.035, h0 = hgt(p);
                float3 n = normalize(float3(-(hgt(p + float2(e, 0)) - h0) / e, -(hgt(p + float2(0, e)) - h0) / e, 1.0));
                float3 key = normalize(float3(-0.45, 0.65, 0.62)), hv = normalize(key + float3(0, 0, 1));
                float2 uv = float2(p.x / 1.25 + 0.5, 0.62 - p.y);
                float3 alb = pat(sat3(float3(uv, 0.0)).xy, uCol.rgb);
                float dif = sat(dot(n, key)), fr = pow(1.0 - n.z, 2.0);
                float3 c = alb * (0.38 + 0.80 * dif) + alb * alb * 0.30 * (1.0 - dif) * smoothstep(0.1, -0.4, p.y);
                c += 1.4 * pow(sat(dot(n, hv)), 70.0);
                float win = smoothstep(0.16, 0.0, length((p - float2(-0.30, 0.38)) * float2(1.0, 1.7)) - 0.08) * n.z;
                c += 0.55 * win;
                c += (alb * 0.5 + 0.5) * float3(0.85, 0.92, 1.0) * fr * sat(0.4 + 0.6 * n.x - 0.3 * n.y) * 0.55;
                float a = sat(0.5 - d / px);
                a *= mix(1.0, 0.55 + 0.45 * fr + 0.4 * win, uCol.a);
                col = float4(sat3(c) * a, a) + col * (1.0 - a);
            }
            return half4(col * uA);
        }
        """;

    /** The surface for a heart: the design's colour shaded top to bottom. */
    static final String PLAIN = """
        float3 pat(float2 uv, float3 b) { return b * (1.10 - 0.28 * uv.y); }
        """;

    /** The surface for a flag heart: the flag itself. */
    static final String FLAG_PAT = """
        float3 pat(float2 uv, float3 b) { return flag(uv); }
        """;

    /** Design ids, after "Your picture" ({@link CustomCharacter#STYLE}). */
    static final int JORDAN_ID = 21, NINJA_ID = 28, SEA_ID = 29;
    private static final String[] FLAGS = {JORDAN, PALESTINE, FRANCE, UK, ENGLAND, RUSSIA, INDIA};

    static boolean isFlag(int style) {
        return style >= JORDAN_ID && style < NINJA_ID;
    }

    /** The bar program for designs 21 to 29. */
    static String source(int style) {
        if (isFlag(style)) return SeekBarShaders.LIB + FLAG_LIB + FLAGS[style - JORDAN_ID] + FLAG;
        return SeekBarShaders.LIB + (style == NINJA_ID ? NINJA : SEA).replace("//@studio", SeekBarShaders.STUDIO);
    }

    /** The heart program for a design's like animation: flags wear their flag, the rest their colour. */
    static String heart(int style) {
        if (isFlag(style)) return HEART_UNIFORMS + FLAG_LIB + FLAGS[style - JORDAN_ID] + FLAG_PAT + HEART;
        return HEART_UNIFORMS + PLAIN + HEART;
    }
}
