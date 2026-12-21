package top.iencand.translex.client.translate.book;

/**
 * 书本 Screen 翻译会话门控。
 *
 * <p>只保留当前 Screen 的 epoch。书本关闭或切换后，旧异步请求即使完成，
 * 也不能再把译文写回新的书本界面。</p>
 */
public final class BookTranslationGate {

    private Object activeSession;
    private long epoch;

    /** 开始一个新的书本会话，并使旧会话失效。 */
    public synchronized long begin(Object session) {
        if (session == null) {
            return -1L;
        }
        activeSession = session;
        return ++epoch;
    }

    /** 当前会话是否仍然有效。 */
    public synchronized boolean isCurrent(Object session, long expectedEpoch) {
        return session != null
                && session == activeSession
                && expectedEpoch == epoch;
    }

    /** 仅关闭当前会话；旧 Screen 的延迟 remove 事件不会误伤新会话。 */
    public synchronized boolean close(Object session) {
        if (session == null || session != activeSession) return false;
        clear();
        return true;
    }

    public synchronized void clear() {
        activeSession = null;
        epoch++;
    }

    public synchronized long epoch() {
        return epoch;
    }
}
