package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class SystemMessagesTest {

    @Test
    void keepsWarningsAndErrorsWithTheExceptionThatFollows() throws Exception {
        SystemMessages log = new SystemMessages();
        log.line("[main] INFO sa.app.Main - started");
        log.line("[sa-render] WARN sa.engine.GlobeEngine - tile failed for 3/4/5");
        log.line("[gps] ERROR sa.app.gps.GpsService - port vanished");
        log.line("java.io.IOException: No such device");
        log.line("\tat sa.app.gps.SerialGps.read(SerialGps.java:88)");
        log.line("Caused by: java.lang.IllegalStateException: closed");
        log.line("[main] DEBUG sa.app.Main - quiet");
        log.line("java.lang.RuntimeException: after a debug line");
        SwingUtilities.invokeAndWait(() -> { });

        List<SystemMessages.Message> all = log.all();
        assertThat(all).hasSize(2);
        assertThat(all.get(0).level()).isEqualTo(SystemMessages.Level.WARN);
        assertThat(all.get(0).text()).isEqualTo("[GlobeEngine]: tile failed for 3/4/5");
        assertThat(all.get(0).cause()).isNull();
        assertThat(all.get(1).level()).isEqualTo(SystemMessages.Level.ERROR);
        assertThat(all.get(1).text()).isEqualTo("[GpsService]: port vanished");
        assertThat(all.get(1).cause()).isEqualTo("IOException");
    }

    @Test
    void ignoresLinesThatAreNotLogRecords() throws Exception {
        SystemMessages log = new SystemMessages();
        log.line("");
        log.line("libpng warning: something from a native library");
        log.line("WARN without brackets");
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(log.count()).isZero();
    }
}
