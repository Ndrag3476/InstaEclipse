package ps.reso.instaeclipse.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import org.junit.Test;

/** Lookup semantics that must match legacy de.robv XposedHelpers (most specific overload wins). */
public class XposedHelpersLookupTest {

    @SuppressWarnings("unused")
    static class Base {
        Object which(Object o) { return "base-object"; }
        Object which(CharSequence s) { return "base-charseq"; }
    }

    @SuppressWarnings("unused")
    static class Sub extends Base {
        @Override Object which(Object o) { return "sub-object"; }
        Object which(String s) { return "sub-string"; }
        Object num(long l) { return "long"; }
        Object num(int i) { return "int"; }
        Object num(Object o) { return "object"; }
        byte b = 7; short sh = 300; char ch = 'A'; int i = 42;
    }

    @SuppressWarnings("unused")
    static class Ctor {
        final String kind;
        Ctor(Object o) { kind = "object"; }
        Ctor(String s) { kind = "string"; }
        Ctor(CharSequence s) { kind = "charseq"; }
    }

    @Test public void mostSpecificOverloadAcrossHierarchy() {
        assertEquals("sub-string", XposedHelpers.callMethod(new Sub(), "which", "x"));
        Method m = XposedHelpers.findMethodBestMatch(Sub.class, "which", StringBuilder.class);
        assertEquals(CharSequence.class, m.getParameterTypes()[0]);
        assertEquals("sub-object", XposedHelpers.callMethod(new Sub(), "which", 1));
    }

    @Test public void primitiveOverloads() {
        assertEquals("int", XposedHelpers.callMethod(new Sub(), "num", 5));
        assertEquals("long", XposedHelpers.callMethod(new Sub(), "num", 5L));
    }

    @Test public void nullArgPicksAReferenceOverload() {
        Method m = XposedHelpers.findMethodBestMatch(Sub.class, "num", new Class<?>[]{null});
        assertSame(Object.class, m.getParameterTypes()[0]);
    }

    @Test public void constructorMostSpecific() {
        assertEquals("string", ((Ctor) XposedHelpers.newInstance(Ctor.class, "x")).kind);
        Constructor<?> c = XposedHelpers.findConstructorBestMatch(Ctor.class, StringBuilder.class);
        assertEquals(CharSequence.class, c.getParameterTypes()[0]);
        assertEquals("object", ((Ctor) XposedHelpers.newInstance(Ctor.class, 3)).kind);
    }

    @Test public void intFieldWidensLikeFieldGetInt() {
        Sub s = new Sub();
        assertEquals(7, XposedHelpers.getIntField(s, "b"));
        assertEquals(300, XposedHelpers.getIntField(s, "sh"));
        assertEquals(65, XposedHelpers.getIntField(s, "ch"));
        assertEquals(42L, XposedHelpers.getLongField(s, "i"));
    }
}
