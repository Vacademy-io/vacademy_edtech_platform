package vacademy.io.common.auth.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * One name for one parameter, for every service. A client may write a parameter as a list,
 * {@code ids[]=a}, and Spring MVC gives it to a handler that asks for {@code ids} when the request
 * has no {@code ids}. Code that reads the request itself, a filter or an interceptor, finds under
 * {@code ids} what the handler will be given.
 *
 * <p>Only a name that is asked for is answered this way. {@code getParameterMap} and
 * {@code getParameterNames} give the names as they were sent, because a signature over all the
 * parameters of a request is calculated from those.
 *
 * <p>The order puts it behind Spring's filter for the form bodies of PUT, PATCH and DELETE (-9900)
 * and before the security chain (-100).
 */
@Component
@Order(ListParameterNameFilter.ORDER)
public class ListParameterNameFilter extends OncePerRequestFilter {

    public static final int ORDER = -110;

    private static final String LIST = "[]";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        chain.doFilter(new ListNames(request), response);
    }

    private static final class ListNames extends HttpServletRequestWrapper {

        private ListNames(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getParameter(String name) {
            String value = super.getParameter(name);
            return value != null || isListName(name) ? value : super.getParameter(name + LIST);
        }

        @Override
        public String[] getParameterValues(String name) {
            String[] values = super.getParameterValues(name);
            return values != null || isListName(name) ? values : super.getParameterValues(name + LIST);
        }

        /** Asked for as a list, a name stands for itself: {@code ids[][]} is no spelling of {@code ids}. */
        private static boolean isListName(String name) {
            return name == null || name.endsWith(LIST);
        }
    }
}
