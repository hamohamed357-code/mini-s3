/**
 * Exception that carries an HTTP status code.
 * Thrown anywhere in the service; the REST layer turns it into a JSON error response.
 */
public class ApiException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }
}
