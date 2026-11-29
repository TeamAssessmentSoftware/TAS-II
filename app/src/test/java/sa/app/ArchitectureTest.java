package sa.app;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Module dependency rules. */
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

    // Only the Cesium binding and keychains may use native code.
    @Test
    void onlyTheCesiumBindingAndKeychainsUseForeignMemory() {
        noClasses().that().resideOutsideOfPackages("sa.engine.cesium..", "sa.app.keychain..")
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

    @Test
    void pluginApiStandsAlone() {
        noClasses().that().resideInAPackage("sa.api..")
            .should().dependOnClassesThat().resideInAnyPackage("sa.core..", "sa.net..", "sa.engine..", "sa.app..")
            .check(classes);
    }
}
