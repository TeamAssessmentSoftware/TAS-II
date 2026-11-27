package sa.app;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The rules in docs/ARCHITECTURE.md, checked on every build. */
class ArchitectureTest {

    private static JavaClasses classes;

    @BeforeAll
    static void load() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("sa");
    }

    @Test
    void coreIsPure() {
        noClasses().that().resideInAPackage("sa.core..")
            .should().dependOnClassesThat().resideInAnyPackage("java.awt..", "javax.swing..", "java.lang.foreign..",
                "org.lwjgl..", "sa.engine..", "sa.net..", "sa.app..")
            .check(classes);
    }

    @Test
    void onlyTheCesiumBindingUsesForeignMemory() {
        noClasses().that().resideOutsideOfPackage("sa.engine.cesium..")
            .should().dependOnClassesThat().resideInAPackage("java.lang.foreign..")
            .check(classes);
    }

    @Test
    void onlyTheRendererUsesLwjgl() {
        noClasses().that().resideOutsideOfPackage("sa.engine.gl..")
            .should().dependOnClassesThat().resideInAPackage("org.lwjgl..")
            .check(classes);
    }

    @Test
    void netKnowsNothingOfTheUi() {
        noClasses().that().resideInAPackage("sa.net..")
            .should().dependOnClassesThat().resideInAnyPackage("java.awt..", "javax.swing..", "sa.engine..", "sa.app..")
            .check(classes);
    }

    @Test
    void oneCameraWriterPerGlobe() {
        noClasses().that().resideOutsideOfPackage("sa.engine..")
            .and().doNotHaveFullyQualifiedName("sa.app.globe.CameraController")
            .should().callMethod(sa.engine.GlobeView.class, "setCamera", sa.engine.CameraState.class)
            .check(classes);
    }
}
