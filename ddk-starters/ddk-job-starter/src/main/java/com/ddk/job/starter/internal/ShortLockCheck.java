package com.ddk.job.starter.internal;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.autoproxy.AutoProxyUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;

import java.lang.reflect.Method;
import java.util.List;
import java.util.TreeSet;

/**
 * 启动时找出没有最短持锁时间的定时任务并警告。
 * <p>
 * 各实例的定时器不会在同一毫秒触发。任务几毫秒就执行完、随即放锁的话，晚一点触发的实例还能再拿到锁，同一轮就执行了两次。
 */
public class ShortLockCheck implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ShortLockCheck.class);

    private final ConfigurableListableBeanFactory beanFactory;

    public ShortLockCheck(ConfigurableListableBeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> jobs = jobsWithoutMinimum();
        if (!jobs.isEmpty()) {
            log.warn("These jobs release their lock as soon as they finish: {}. A job that is done within milliseconds can then run again in the same "
                    + "round on another instance, whose timer fires a little later. Set lockAtLeastFor on @SchedulerLock, or ddk.job.lock.at-least-for "
                    + "for all jobs, to more than the clocks differ and less than the time between two rounds, for example 5s", String.join(", ", jobs));
        }
    }

    List<String> jobsWithoutMinimum() {
        TreeSet<String> jobs = new TreeSet<>();
        for (String name : beanFactory.getBeanNamesForType(Object.class, false, false)) {
            Class<?> type = AutoProxyUtils.determineTargetClass(beanFactory, name);
            if (type == null || !AnnotationUtils.isCandidateClass(type, SchedulerLock.class)) {
                continue;
            }
            for (Method method : MethodIntrospector.selectMethods(type, ShortLockCheck::releasesAtOnce)) {
                SchedulerLock lock = AnnotatedElementUtils.findMergedAnnotation(method, SchedulerLock.class);
                jobs.add(lock == null ? method.getName() : lock.name());
            }
        }
        return List.copyOf(jobs);
    }

    private static boolean releasesAtOnce(Method method) {
        SchedulerLock lock = AnnotatedElementUtils.findMergedAnnotation(method, SchedulerLock.class);
        return lock != null && lock.lockAtLeastFor().isEmpty()
                && (AnnotatedElementUtils.hasAnnotation(method, Scheduled.class) || AnnotatedElementUtils.hasAnnotation(method, Schedules.class));
    }
}
