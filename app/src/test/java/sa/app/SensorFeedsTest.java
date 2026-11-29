package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import sa.app.model.SensorFeeds;

class SensorFeedsTest {

    @Test
    void keepsUsableFeedsAndExplainsTheRest() {
        assertThat(SensorFeeds.problem(new SensorFeeds.Feed("Gate", "rtsp://10.0.0.5:554/live"))).isNull();
        assertThat(SensorFeeds.problem(new SensorFeeds.Feed("Drone", "udp://@:5600"))).isNull();
        assertThat(SensorFeeds.problem(new SensorFeeds.Feed("", "rtsp://h/x"))).isEqualTo("Enter a name");
        assertThat(SensorFeeds.problem(new SensorFeeds.Feed("Bad", "file:///etc/passwd"))).contains("must start");
        List<SensorFeeds.Feed> in = List.of(new SensorFeeds.Feed("Gate", "rtsp://10.0.0.5/live"));
        assertThat(SensorFeeds.parse(SensorFeeds.format(in) + "\nbroken line\nX\tjavascript:alert(1)")).isEqualTo(in);
    }
}
