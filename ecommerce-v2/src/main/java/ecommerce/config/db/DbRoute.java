package ecommerce.config.db;

/**
 * إلى أين يذهب الاستعلام: القاعدة الأساسية (كتابة + قراءة حديثة) أو نسخة القراءة (Read Replica).
 *
 * القاعدة: معاملة readOnly تذهب للنسخة، وأي شيء آخر للأساسية.
 * ونستطيع إجبار الطلب الحالي على الأساسية (مثلاً: المستخدم كتب شيئاً للتو ويجب أن يراه فوراً).
 */
public final class DbRoute {

    public enum Target { PRIMARY, REPLICA }

    /** عدّاد بدل boolean حتى يعمل الإجبار المتداخل بشكل صحيح. */
    private static final ThreadLocal<int[]> FORCE_PRIMARY = ThreadLocal.withInitial(() -> new int[1]);

    private DbRoute() {}

    public static boolean isPrimaryForced() {
        return FORCE_PRIMARY.get()[0] > 0;
    }

    /** استعمال: {@code try (var p = DbRoute.primary()) { ... }} */
    public static Scope primary() {
        FORCE_PRIMARY.get()[0]++;
        return () -> {
            int[] c = FORCE_PRIMARY.get();
            if (--c[0] <= 0) FORCE_PRIMARY.remove();
        };
    }

    /** يُستدعى في نهاية كل طلب HTTP حتى لا تبقى القيمة عالقة في الـ thread. */
    public static void clear() {
        FORCE_PRIMARY.remove();
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
