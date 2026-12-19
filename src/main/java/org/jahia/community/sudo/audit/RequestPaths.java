package org.jahia.community.sudo.audit;

import javax.servlet.http.HttpServletRequest;

/** The path of a request as the container maps it, written next to the raw URI in an audit line. */
public final class RequestPaths {

    private RequestPaths() {
        // static helpers only
    }

    /** @return the path that the container maps the request on: the servlet path, then the path info if any */
    public static String mappedPath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        String pathInfo = request.getPathInfo();
        return (servletPath == null ? "" : servletPath) + (pathInfo == null ? "" : pathInfo);
    }
}
