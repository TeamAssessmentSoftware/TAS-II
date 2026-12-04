package sa.core.coord;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

class GarsTest {

    @Test
    void matchesGeographicLib() {
        List<String> wrong = new ArrayList<>();
        for (JsonElement el : Vectors.load("gars.json").getAsJsonArray("cases")) {
            JsonObject c = el.getAsJsonObject();
            double lat = c.get("lat").getAsDouble();
            double lon = c.get("lon").getAsDouble();
            String ref = c.get("gars").getAsString();
            String ours = Gars.format(lat, lon);
            if (!ours.equals(ref) || !Gars.cell30(lat, lon).equals(ref.substring(0, 5))) {
                wrong.add(lat + "," + lon + " ours " + ours + " ref " + ref);
            }
        }
        assertThat(wrong).isEmpty();
    }
}
