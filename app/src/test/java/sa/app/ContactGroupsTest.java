package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import sa.app.model.ContactGroups;

class ContactGroupsTest {

    @Test
    void groupsSurviveSaving() {
        List<ContactGroups.Group> in = List.of(new ContactGroups.Group("Alpha", List.of("ANDROID-1", "ANDROID-2")),
            new ContactGroups.Group("Empty", List.of()));
        assertThat(ContactGroups.parse(ContactGroups.format(in))).isEqualTo(in);
    }

    @Test
    void namesStayOnOneLineAndDuplicatesAreDropped() {
        ContactGroups.Group g = new ContactGroups.Group(" Red\tTeam\n", List.of("a", "a", "b"));
        assertThat(g.name()).isEqualTo("Red Team");
        assertThat(g.members()).containsExactly("a", "b");
        assertThat(ContactGroups.parse("Red\ta\nRed\tb\n\n")).hasSize(1);
    }
}
