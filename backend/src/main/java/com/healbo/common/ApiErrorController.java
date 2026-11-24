package com.healbo.common;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
public class ApiErrorController implements ErrorController {
    private static final String ERROR_PATH = "/error";

    private final ApiErrorWriter errorWriter;

    public ApiErrorController(ApiErrorWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @RequestMapping(ERROR_PATH)
    public void handleError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Object statusAttribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        Integer statusCode = statusAttribute instanceof Integer value ? value : null;
        HttpStatus status = statusCode == null
            ? HttpStatus.INTERNAL_SERVER_ERROR
            : HttpStatus.resolve(statusCode);
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        response.setStatus(status.value());
        errorWriter.write(response, errorWriter.create(request, status, errorWriter.safeMessage(status)));
    }
}
