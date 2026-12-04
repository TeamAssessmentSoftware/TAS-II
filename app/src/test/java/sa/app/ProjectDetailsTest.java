package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.app.model.ProjectDetails;

class ProjectDetailsTest {

    @TempDir
    Path tmp;

    @Test
    void detailsSurviveSavingAndMissingOnesFallBackToTheFileName() throws Exception {
        Path project = tmp.resolve("Ops North.tasii");
        assertThat(ProjectDetails.load(project).title()).isEqualTo("Ops North");
        ProjectDetails d = new ProjectDetails(" Ops North ", "AB12", "Patrol", "2026-11-29", "", "18SUJ 23487 06483",
            "line one\nline two");
        d.save(project);
        assertThat(ProjectDetails.load(project)).isEqualTo(new ProjectDetails("Ops North", "AB12", "Patrol",
            "2026-11-29", "", "18SUJ 23487 06483", "line one\nline two"));
        Files.writeString(ProjectDetails.fileFor(project), "{ broken");
        assertThat(ProjectDetails.load(project).title()).isEqualTo("Ops North");
        assertThat(ProjectDetails.load(project).id()).isEmpty();
    }
}
