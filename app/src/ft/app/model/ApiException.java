package ft.app.model;

/**
 * API 调用失败异常（Model 层）。
 *
 * <p><b>职责</b>：承载服务端返回的非 2xx HTTP 状态码与错误信息，替代原先
 * {@code DesktopApp.check(ApiResult)} 抛出的 {@code IllegalStateException}。
 * 由于继承自 {@code IllegalStateException}，原有以 {@code Exception} 捕获并读取
 * {@code getMessage()} 的错误提示语义完全不变。</p>
 *
 * <p><b>错误语义</b>：错误信息取自服务端 JSON 的 {@code err} 字段（缺失时回退到原始响应体），
 * 与迁移前 {@code check()} 的行为一致；本类不打印堆栈、不泄漏口令。</p>
 *
 * <p><b>与谁交互</b>：由 {@link ApiClientImpl} 在响应状态码非 2xx 时抛出，由 Presenter 捕获后
 * 通过 View 的 {@code showError(String)} 回调展示。</p>
 */
public class ApiException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    /** HTTP 状态码（如 400、401、409、500）。 */
    private final int status;

    /**
     * 构造异常。
     *
     * @param status  服务端 HTTP 状态码
     * @param message 服务端错误信息（{@code err} 或原始响应体）
     */
    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    /** @return 服务端 HTTP 状态码 */
    public int status() {
        return status;
    }
}
