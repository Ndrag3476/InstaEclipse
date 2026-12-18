#!/usr/bin/env python3
"""API 102 packaging gate (API 102 gates). Fails on:

  * any reference to de.robv.android.xposed (legacy API) by a class that is not
    on the legacy-entry allowlist below (the legacy entry stays
    packaged so legacy frameworks get one loud unsupported message instead of
    silence). References are attributed
    per referencing class (hierarchy, signatures, code operands, annotations,
    static values, catch types, const-string loads), so a legacy reference
    from any other class -- including the modern entry -- still fails, as do
    legacy type ids that no class can be attributed to and dex parse errors
    (fail closed: unparseable means unprovable);
  * libxposed API classes *defined* in the APK (it is compileOnly; the framework provides it);
  * an assets/xposed_init whose content is not exactly the allowlisted legacy
    entry, or any api-82 jar inside the APK;
  * missing/incorrect META-INF/xposed/{module.prop,java_init.list,scope.list};
  * a java_init.list entry whose class is not defined in the APK's dex.

Usage: check-api102-apk.py <apk> [--target-api 102]
"""
import re
import struct
import sys
import zipfile

LEGACY_PREFIX = "Lde/robv/android/xposed/"
LEGACY_BYTE = b"Lde/robv/android/xposed/"
LIBXPOSED_PREFIX = "Lio/github/libxposed/api/"
PKG_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")

# Legacy-entry surface allowlist (B3 item 3.2). Keep in sync with scan-apk.py.
# assets/xposed_init may name exactly this entry and nothing else:
ALLOWED_XPOSED_INIT = "ps.reso.instaeclipse.Xposed.LegacyEntry"
# Only these classes may reference de.robv.android.xposed. Enumerated from the
# built APKs (debug + release): LegacyEntry implements the legacy hook
# interfaces; LegacyBackend calls the legacy API directly plus its two
# anonymous classes ($1 = XC_MethodHook subclass, $2 = Unhook wrapper holding
# a de.robv Unhook). No de.robv class is defined in the APK.
ALLOWED_LEGACY_CLASSES = {
    "Lps/reso/instaeclipse/Xposed/LegacyEntry;",
    "Lps/reso/instaeclipse/xposedcompat/LegacyBackend;",
    "Lps/reso/instaeclipse/xposedcompat/LegacyBackend$1;",
    "Lps/reso/instaeclipse/xposedcompat/LegacyBackend$2;",
}
LEGACY_STRINGS = ("de.robv.android.xposed", "de/robv/android/xposed")


def uleb(buf, off):
    result = shift = 0
    while True:
        if off >= len(buf):
            raise ValueError("uleb128 out of range")
        b = buf[off]; off += 1
        result |= (b & 0x7F) << shift
        if b < 0x80:
            return result, off
        shift += 7
        if shift > 35:
            raise ValueError("uleb128 too long")


def sleb(buf, off):
    result = shift = 0
    while True:
        if off >= len(buf):
            raise ValueError("sleb128 out of range")
        b = buf[off]; off += 1
        result |= (b & 0x7F) << shift
        shift += 7
        if b < 0x80:
            if b & 0x40 and shift < 32:
                result |= -(1 << shift)
            if shift > 35:
                raise ValueError("sleb128 too long")
            return result, off


# Dalvik opcode formats: opcode -> (code_units, ref_kind) where ref_kind is
# T type_idx, S string_idx, J string_idx(32-bit), F field_idx, M method_idx,
# P proto_idx, H method_handle_idx, C call_site_idx, B method+proto_idx
# (invoke-polymorphic), "-" no indexed reference.
def _opcode_table():
    t = {}
    for op in (0x01, 0x04, 0x07, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11,
               0x12, 0x1D, 0x1E, 0x21, 0x27, 0x28):
        t[op] = (1, "-")  # 10x/11x/12x/11n/10t
    for op in list(range(0x7B, 0x90)) + list(range(0xB0, 0xD0)):
        t[op] = (1, "-")  # 12x unary ops and binop/2addr
    for op in (0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x29,
               0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37,
               0x38, 0x39, 0x3A, 0x3B, 0x3C, 0x3D,
               0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x4D,
               0x4E, 0x4F, 0x50, 0x51,
               0x90, 0x91, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9A,
               0x9B, 0x9C, 0x9D, 0x9E, 0x9F, 0xA0, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5,
               0xA6, 0xA7, 0xA8, 0xA9, 0xAA, 0xAB, 0xAC, 0xAD, 0xAE, 0xAF,
               0xD0, 0xD1, 0xD2, 0xD3, 0xD4, 0xD5, 0xD6, 0xD7, 0xD8, 0xD9,
               0xDA, 0xDB, 0xDC, 0xDD, 0xDE, 0xDF, 0xE0, 0xE1, 0xE2):
        t[op] = (2, "-")  # 20t/21t/21s/21h/22t/22s/22b/23x/22x
    for op in (0x03, 0x06, 0x09, 0x14, 0x17, 0x26, 0x2A, 0x2B, 0x2C):
        t[op] = (3, "-")  # 30t/31i/31t/32x
    t[0x18] = (5, "-")  # 51l const-wide
    t[0x1A] = (2, "S")  # const-string
    t[0x1B] = (3, "J")  # const-string/jumbo
    for op in (0x1C, 0x1F, 0x20, 0x22, 0x23):
        t[op] = (2, "T")  # const-class/check-cast/instance-of/new-*/new-array
    t[0x24] = (3, "T"); t[0x25] = (3, "T")  # filled-new-array(+range)
    for op in range(0x52, 0x6E):
        t[op] = (2, "F")  # iget/iput/sget/sput family
    for op in (0x6E, 0x6F, 0x70, 0x71, 0x72, 0x74, 0x75, 0x76, 0x77, 0x78):
        t[op] = (3, "M")  # invoke-* (+range)
    t[0xFA] = (4, "B"); t[0xFB] = (4, "B")  # invoke-polymorphic(+range)
    t[0xFC] = (3, "C"); t[0xFD] = (3, "C")  # invoke-custom(+range)
    t[0xFE] = (2, "H")  # const-method-handle
    t[0xFF] = (2, "P")  # const-method-type
    return t


OPCODES = _opcode_table()


class DexScan:
    """Minimal standard-library DEX reader attributing indexed references
    (types/methods/fields/protos/strings/catch types) to defined classes."""

    def __init__(self, d):
        self.d = d
        self.errors = []
        self.strings = self._strings()
        self.types = self._types()
        self.protos = self._protos()
        self.fields = self._fields()
        self.methods = self._methods()
        self.call_sites = self._map_section(0x0007, 4)
        self.handles = self._map_section(0x0008, 8)
        size, off = struct.unpack_from("<II", d, 0x60)
        self.classes = [struct.unpack_from("<IIIIIIII", d, off + 32 * i) for i in range(size)]

    def _pairs(self, at):
        return struct.unpack_from("<II", self.d, at)

    def _strings(self):
        size, off = self._pairs(0x38)
        out = []
        for i in range(size):
            (soff,) = struct.unpack_from("<I", self.d, off + 4 * i)
            _, p = uleb(self.d, soff)
            end = self.d.index(b"\x00", p)
            out.append(self.d[p:end].decode("utf-8", "replace"))
        return out

    def _types(self):
        size, off = self._pairs(0x40)
        return [self.strings[struct.unpack_from("<I", self.d, off + 4 * i)[0]]
                for i in range(size)]

    def _type_list(self, off):
        if off == 0:
            return []
        (size,) = struct.unpack_from("<I", self.d, off)
        return [struct.unpack_from("<H", self.d, off + 4 + 2 * i)[0] for i in range(size)]

    def _protos(self):
        size, off = self._pairs(0x48)
        out = []
        for i in range(size):
            _shorty, ret, params_off = struct.unpack_from("<III", self.d, off + 12 * i)
            out.append((ret, self._type_list(params_off)))
        return out

    def _fields(self):
        size, off = self._pairs(0x50)
        return [struct.unpack_from("<HHI", self.d, off + 8 * i) for i in range(size)]

    def _methods(self):
        size, off = self._pairs(0x58)
        return [struct.unpack_from("<HHI", self.d, off + 8 * i) for i in range(size)]

    def _map_section(self, want, item_size):
        try:
            (map_off,) = struct.unpack_from("<I", self.d, 0x34)
            if map_off == 0:
                return []
            (cnt,) = struct.unpack_from("<I", self.d, map_off)
            if cnt > 100000:
                return []
            for i in range(cnt):
                typ, _unused, sz, o = struct.unpack_from("<HHII", self.d, map_off + 4 + 12 * i)
                if typ == want:
                    if item_size == 4:
                        return [struct.unpack_from("<I", self.d, o + 4 * j)[0] for j in range(sz)]
                    return [struct.unpack_from("<HHI", self.d, o + 8 * j) for j in range(sz)]
        except Exception:
            pass
        return []

    # Reference resolution (descriptors) -----------------------------------
    def type_desc(self, idx):
        if 0 <= idx < len(self.types):
            return self.types[idx]
        raise ValueError(f"type idx out of range: {idx}")

    def proto_descs(self, pidx, acc):
        if not (0 <= pidx < len(self.protos)):
            raise ValueError(f"proto idx out of range: {pidx}")
        ret, params = self.protos[pidx]
        acc.add(self.type_desc(ret))
        for p in params:
            acc.add(self.type_desc(p))

    def field_descs(self, fidx, acc):
        if not (0 <= fidx < len(self.fields)):
            raise ValueError(f"field idx out of range: {fidx}")
        cidx, tidx, _name = self.fields[fidx]
        acc.add(self.type_desc(cidx)); acc.add(self.type_desc(tidx))

    def method_descs(self, midx, acc):
        if not (0 <= midx < len(self.methods)):
            raise ValueError(f"method idx out of range: {midx}")
        cidx, pidx, _name = self.methods[midx]
        acc.add(self.type_desc(cidx))
        self.proto_descs(pidx, acc)

    def handle_descs(self, hidx, acc):
        if not (0 <= hidx < len(self.handles)):
            raise ValueError(f"method handle idx out of range: {hidx}")
        kind, _unused, fid = self.handles[hidx]
        if kind <= 2:
            self.method_descs(fid, acc)
        else:
            self.field_descs(fid, acc)

    def string_is_legacy(self, sidx):
        if not (0 <= sidx < len(self.strings)):
            raise ValueError(f"string idx out of range: {sidx}")
        s = self.strings[sidx]
        return any(p in s for p in LEGACY_STRINGS)

    # Encoded values (static initializers, annotations, call sites) -------
    def encoded_value(self, off, acc):
        d = self.d
        if off >= len(d):
            raise ValueError("encoded_value out of range")
        b = d[off]; off += 1
        vtype, varg = b & 0x1F, b >> 5
        if vtype == 0x1C:  # ARRAY
            size, off = uleb(d, off)
            for _ in range(size):
                off = self.encoded_value(off, acc)
            return off
        if vtype == 0x1D:  # ANNOTATION
            tidx, off = uleb(d, off)
            acc.add(self.type_desc(tidx))
            size, off = uleb(d, off)
            for _ in range(size):
                _name, off = uleb(d, off)
                off = self.encoded_value(off, acc)
            return off
        if vtype in (0x1E, 0x1F):  # NULL, BOOLEAN: no payload bytes
            return off
        nbytes = varg + 1
        if off + nbytes > len(d):
            raise ValueError("encoded_value truncated")
        val = int.from_bytes(d[off:off + nbytes], "little")
        off += nbytes
        if vtype == 0x17:  # STRING
            if self.string_is_legacy(val):
                acc.add(LEGACY_PREFIX + "\x00string")
        elif vtype == 0x18:  # TYPE
            acc.add(self.type_desc(val))
        elif vtype in (0x19, 0x1B):  # FIELD, ENUM
            self.field_descs(val, acc)
        elif vtype == 0x1A:  # METHOD
            self.method_descs(val, acc)
        elif vtype == 0x0C:  # METHOD_TYPE
            self.proto_descs(val, acc)
        elif vtype == 0x0D:  # METHOD_HANDLE
            self.handle_descs(val, acc)
        return off

    def encoded_array(self, off, acc):
        size, off = uleb(self.d, off)
        for _ in range(size):
            off = self.encoded_value(off, acc)
        return off

    def call_site_descs(self, csidx, acc):
        if not (0 <= csidx < len(self.call_sites)):
            raise ValueError(f"call_site idx out of range: {csidx}")
        self.encoded_array(self.call_sites[csidx], acc)

    # Annotations ----------------------------------------------------------
    def annotation_set(self, off, acc):
        (size,) = struct.unpack_from("<I", self.d, off)
        for i in range(size):
            (aoff,) = struct.unpack_from("<I", self.d, off + 4 + 4 * i)
            if aoff:
                tidx, p = uleb(self.d, aoff + 1)  # skip visibility byte
                acc.add(self.type_desc(tidx))
                esize, p = uleb(self.d, p)
                for _ in range(esize):
                    _name, p = uleb(self.d, p)
                    p = self.encoded_value(p, acc)

    def annotations_dir(self, off, acc):
        if off == 0:
            return
        class_ann, fsz, msz, psz = struct.unpack_from("<IIII", self.d, off)
        if class_ann:
            self.annotation_set(class_ann, acc)
        p = off + 16
        for _ in range(fsz + msz):
            _idx, aoff = struct.unpack_from("<II", self.d, p); p += 8
            if aoff:
                self.annotation_set(aoff, acc)
        for _ in range(psz):  # parameter annotations: set-ref lists
            _idx, aoff = struct.unpack_from("<II", self.d, p); p += 8
            if aoff:
                (rsize,) = struct.unpack_from("<I", self.d, aoff)
                for j in range(rsize):
                    (soff,) = struct.unpack_from("<I", self.d, aoff + 4 + 4 * j)
                    if soff:
                        self.annotation_set(soff, acc)

    # Code -----------------------------------------------------------------
    def code_refs(self, code_off, acc):
        d = self.d
        _regs, _ins, _outs, tries_size, _dbg, insns_size = \
            struct.unpack_from("<HHHHII", d, code_off)
        base = code_off + 16
        pos = 0
        while pos < insns_size:
            word = struct.unpack_from("<H", d, base + 2 * pos)[0]
            op = word & 0xFF
            if op == 0x00:  # nop, or a switch/array payload (ident in this word)
                if word == 0:
                    pos += 1
                    continue
                if word == 0x0100:  # packed-switch payload
                    size = struct.unpack_from("<H", d, base + 2 * (pos + 1))[0]
                    pos += 4 + 2 * size
                elif word == 0x0200:  # sparse-switch payload
                    size = struct.unpack_from("<H", d, base + 2 * (pos + 1))[0]
                    pos += 2 + 4 * size
                elif word == 0x0300:  # fill-array-data payload
                    width = struct.unpack_from("<H", d, base + 2 * (pos + 1))[0]
                    sz = struct.unpack_from("<I", d, base + 2 * (pos + 2))[0]
                    pos += 4 + (sz * width + 1) // 2
                else:
                    raise ValueError(f"unknown pseudo-opcode 0x{word:04x} at unit {pos}")
                continue
            spec = OPCODES.get(op)
            if spec is None:
                raise ValueError(f"unsupported opcode 0x{op:02x} at code unit {pos}")
            units, kind = spec
            if pos + units > insns_size:
                raise ValueError(f"instruction overruns code item at unit {pos} (0x{op:02x})")
            if kind != "-":
                w1 = struct.unpack_from("<H", d, base + 2 * (pos + 1))[0]
                if kind == "T":
                    acc.add(self.type_desc(w1))
                elif kind == "S":
                    if self.string_is_legacy(w1):
                        acc.add(LEGACY_PREFIX + "\x00string")
                elif kind == "J":
                    sidx = struct.unpack_from("<I", d, base + 2 * (pos + 1))[0]
                    if self.string_is_legacy(sidx):
                        acc.add(LEGACY_PREFIX + "\x00string")
                elif kind == "F":
                    self.field_descs(w1, acc)
                elif kind == "M":
                    self.method_descs(w1, acc)
                elif kind == "P":
                    self.proto_descs(w1, acc)
                elif kind == "H":
                    self.handle_descs(w1, acc)
                elif kind == "C":
                    self.call_site_descs(w1, acc)
                elif kind == "B":
                    self.method_descs(w1, acc)
                    w2 = struct.unpack_from("<H", d, base + 2 * (pos + 2))[0]
                    self.proto_descs(w2, acc)
            pos += units
        if pos != insns_size:
            raise ValueError(f"insn walk ended at {pos}, insns_size={insns_size}")
        if tries_size:
            self._catch_refs(base, insns_size, tries_size, acc)

    def _catch_refs(self, base, insns_size, tries_size, acc):
        d = self.d
        tries_off = base + 2 * insns_size + (2 if insns_size % 2 else 0)
        list_off = tries_off + 8 * tries_size
        seen = set()
        for i in range(tries_size):
            _start, _count, handler_off = struct.unpack_from("<IHH", d, tries_off + 8 * i)
            if handler_off in seen:
                continue
            seen.add(handler_off)
            size, q = sleb(d, list_off + handler_off)
            for _ in range(abs(size)):
                tidx, q = uleb(d, q)
                acc.add(self.type_desc(tidx))
                _addr, q = uleb(d, q)
            if size <= 0:
                _addr, q = uleb(d, q)

    # Per-class scan --------------------------------------------------------
    def class_refs(self, cdef):
        acc = set()
        (class_idx, _access, super_idx, interfaces_off, _src,
         annot_off, data_off, static_values_off) = cdef
        acc.add(self.type_desc(class_idx))
        if super_idx != 0xFFFFFFFF:
            acc.add(self.type_desc(super_idx))
        for tidx in self._type_list(interfaces_off):
            acc.add(self.type_desc(tidx))
        if static_values_off:
            self.encoded_array(static_values_off, acc)
        if annot_off:
            self.annotations_dir(annot_off, acc)
        if data_off:
            self._class_data_refs(data_off, acc)
        return acc

    def _class_data_refs(self, off, acc):
        d = self.d
        p = off
        sf, p = uleb(d, p); inf, p = uleb(d, p); dm, p = uleb(d, p); vm, p = uleb(d, p)
        for count in (sf, inf):  # idx diffs reset per list
            fidx = 0
            for _ in range(count):
                diff, p = uleb(d, p); fidx += diff
                _flags, p = uleb(d, p)
                self.field_descs(fidx, acc)
        for count in (dm, vm):
            midx = 0
            for _ in range(count):
                diff, p = uleb(d, p); midx += diff
                _flags, p = uleb(d, p)
                code_off, p = uleb(d, p)
                self.method_descs(midx, acc)
                if code_off:
                    self.code_refs(code_off, acc)

    def defined_classes(self):
        return {self.types[c[0]] for c in self.classes if 0 <= c[0] < len(self.types)}

    def scan(self):
        """Return (flagged_class_descs, unattributed_legacy_type_descs, errors).

        A class is flagged when any reference attributed to it is a
        de.robv.android.xposed type (or a string naming one). Legacy type
        ids collected by no class are unattributed and must fail closed."""
        legacy_tidx = {i for i, t in enumerate(self.types) if t.startswith(LEGACY_PREFIX)}
        collected = set()
        flagged = []
        for cdef in self.classes:
            cdesc = self.types[cdef[0]] if 0 <= cdef[0] < len(self.types) else f"<bad class {cdef[0]}>"
            try:
                refs = self.class_refs(cdef)
            except Exception as e:
                self.errors.append(f"{cdesc}: {e}")
                continue
            for i in legacy_tidx:
                if self.types[i] in refs:
                    collected.add(i)
            if any(r.startswith(LEGACY_PREFIX) for r in refs):
                flagged.append(cdesc)
        unattributed = sorted(self.types[i] for i in legacy_tidx - collected)
        return flagged, unattributed, self.errors


def parse_props(text):
    props = {}
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip()
    return props


def check(apk, target_api=102):
    errors = []
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        for n in names:
            if re.search(r"api-82[^/]*\.jar$", n):
                errors.append(f"legacy jar present: {n}")
        defined = set()
        for n in sorted(x for x in names if re.fullmatch(r"classes\d*\.dex", x)):
            d = z.read(n)
            try:
                scan = DexScan(d)
            except Exception as e:
                errors.append(f"{n}: cannot parse dex for legacy attribution: {e}")
                continue
            cls = scan.defined_classes()
            bundled = sorted(c for c in cls if c.startswith(LIBXPOSED_PREFIX))
            if bundled:
                errors.append(f"{n}: bundles libxposed API classes (must be compileOnly): {bundled[:3]}")
            defined |= cls
            flagged, unattributed, scan_errors = scan.scan()
            for f in flagged:
                if f not in ALLOWED_LEGACY_CLASSES:
                    errors.append(f"{n}: {f} references de.robv.android.xposed (outside legacy-entry allowlist)")
            for t in unattributed:
                errors.append(f"{n}: de.robv.android.xposed type {t} is not attributed to any class")
            for e in scan_errors:
                errors.append(f"{n}: legacy attribution failed for {e}")
            if LEGACY_BYTE in d and not flagged and not unattributed and not scan_errors:
                errors.append(f"{n}: de.robv.android.xposed byte pattern present but unattributed")

        def read(name):
            try:
                return z.read(name).decode("utf-8")
            except KeyError:
                errors.append(f"missing {name}")
                return None

        # Legacy entry list: only the exact allowlisted entry may be packaged.
        if "assets/xposed_init" in names:
            init_lines = z.read("assets/xposed_init").decode("utf-8", "replace").splitlines()
            if init_lines != [ALLOWED_XPOSED_INIT]:
                errors.append(
                    f"assets/xposed_init content is not exactly the allowlisted legacy entry "
                    f"({ALLOWED_XPOSED_INIT}): {init_lines!r}")
            elif "L" + ALLOWED_XPOSED_INIT.replace(".", "/") + ";" not in defined:
                errors.append(f"assets/xposed_init entry {ALLOWED_XPOSED_INIT} is not defined in the APK's dex")

        prop = read("META-INF/xposed/module.prop")
        if prop is not None:
            p = parse_props(prop)
            for key in ("minApiVersion", "targetApiVersion"):
                if not p.get(key, "").isdigit():
                    errors.append(f"module.prop: {key} missing or not an integer")
            if p.get("targetApiVersion", "").isdigit() and int(p["targetApiVersion"]) != target_api:
                errors.append(f"module.prop: targetApiVersion={p['targetApiVersion']}, expected {target_api}")
            if p.get("minApiVersion", "").isdigit() and p.get("targetApiVersion", "").isdigit() \
                    and int(p["minApiVersion"]) > int(p["targetApiVersion"]):
                errors.append("module.prop: minApiVersion > targetApiVersion")
            if "staticScope" in p and p["staticScope"] not in ("true", "false"):
                errors.append("module.prop: staticScope must be true or false")
        init = read("META-INF/xposed/java_init.list")
        if init is not None:
            entries = [l.strip() for l in init.splitlines() if l.strip() and not l.startswith("#")]
            if not entries:
                errors.append("java_init.list is empty")
            for e in entries:
                if "L" + e.replace(".", "/") + ";" not in defined:
                    errors.append(f"java_init.list: {e} is not defined in the APK's dex")
        scope = read("META-INF/xposed/scope.list")
        if scope is not None:
            pkgs = [l.strip() for l in scope.splitlines() if l.strip()]
            if not pkgs:
                errors.append("scope.list is empty")
            for s in pkgs:
                if not PKG_RE.match(s):
                    errors.append(f"scope.list: invalid package name {s!r}")
            if len(set(pkgs)) != len(pkgs):
                errors.append("scope.list: duplicate package")
    return errors


def main():
    args = sys.argv[1:]
    target = 102
    if "--target-api" in args:
        i = args.index("--target-api"); target = int(args[i + 1]); del args[i:i + 2]
    if len(args) != 1:
        print(__doc__); sys.exit(2)
    errors = check(args[0], target)
    for e in errors:
        print(f"::error title=API 102 APK scan::{e}")
    print(f"API102-APK-SCAN {args[0]}: {'FAIL' if errors else 'PASS'} ({len(errors)} problem(s))")
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()
