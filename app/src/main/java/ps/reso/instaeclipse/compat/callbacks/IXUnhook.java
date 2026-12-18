package ps.reso.instaeclipse.compat.callbacks;

public interface IXUnhook<T> {
    T getCallback();
    void unhook();
}
