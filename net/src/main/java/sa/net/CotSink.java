package sa.net;

import sa.core.cot.CotEvent;

/** Receives decoded CoT from a transport, on that transport's own thread. */
@FunctionalInterface
public interface CotSink {

    void accept(CotEvent event, String source);
}
