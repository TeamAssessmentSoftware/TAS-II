package sa.engine.gl;

/** Child process that exits 0 when the system OpenGL makes a 4.1 core context, used on Windows to pick a renderer. */
public final class GlProbe {

    private GlProbe() {
    }

    public static void main(String[] args) {
        try (GlContext ctx = GlContext.createOffscreen()) {
            System.out.println(ctx.describe());
            System.exit(0);
        } catch (Throwable t) {
            System.exit(1);
        }
    }
}
