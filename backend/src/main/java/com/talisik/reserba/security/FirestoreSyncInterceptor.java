package com.talisik.reserba.security;

import java.util.concurrent.locks.ReentrantLock;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;

import com.talisik.reserba.service.ReserbaService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Keeps the current single-server business-rule service backed by Firestore between API calls. */
@Component
public class FirestoreSyncInterceptor implements HandlerInterceptor {
    private static final String LOCK_ATTRIBUTE = FirestoreSyncInterceptor.class.getName() + ".locked";

    private final ReserbaService service;
    private final ReentrantLock requestLock = new ReentrantLock(true);

    public FirestoreSyncInterceptor(ReserbaService service) {
        this.service = service;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        requestLock.lock();
        try {
            service.reloadFromFirestore();
            request.setAttribute(LOCK_ATTRIBUTE, Boolean.TRUE);
            return true;
        } catch (RuntimeException e) {
            requestLock.unlock();
            throw e;
        }
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler,
                           ModelAndView modelAndView) {
        if (Boolean.TRUE.equals(request.getAttribute(LOCK_ATTRIBUTE))) service.persistToFirestore();
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        if (Boolean.TRUE.equals(request.getAttribute(LOCK_ATTRIBUTE))) requestLock.unlock();
    }
}
