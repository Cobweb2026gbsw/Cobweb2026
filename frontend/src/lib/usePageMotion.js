import { useCallback, useEffect, useRef } from 'react';
import { useLocation } from 'react-router-dom';

const REDUCED_MOTION = '(prefers-reduced-motion: reduce)';
const MOTION_CLASS = 'cw-motion-enter';

export default function usePageMotion() {
  const { pathname, search } = useLocation();
  const previousLocation = useRef(null);
  const timer = useRef(null);
  const animatedTarget = useRef(null);

  const animate = useCallback((target) => {
    if (window.matchMedia?.(REDUCED_MOTION).matches) return;
    const element = target || document.querySelector('.cw-route-content') || document.querySelector('.cw-app-content');
    if (!element) return;

    window.clearTimeout(timer.current);
    if (animatedTarget.current && animatedTarget.current !== element) {
      animatedTarget.current.classList.remove(MOTION_CLASS);
    }
    animatedTarget.current = element;
    element.classList.remove(MOTION_CLASS);
    void element.offsetWidth;
    element.classList.add(MOTION_CLASS);
    timer.current = window.setTimeout(() => {
      element.classList.remove(MOTION_CLASS);
      if (animatedTarget.current === element) animatedTarget.current = null;
    }, 720);
  }, []);

  useEffect(() => {
    const currentLocation = `${pathname}${search}`;
    if (previousLocation.current !== null && previousLocation.current !== currentLocation) {
      animate();
    }
    previousLocation.current = currentLocation;
  }, [animate, pathname, search]);

  useEffect(() => {
    const handlePagination = (event) => {
      const target = event.target;
      const button = target instanceof Element ? target.closest('.cw-pager button') : null;
      if (!button || button.disabled || button.getAttribute('aria-disabled') === 'true') return;
      animate(button.closest('.cw-route-content, .cw-app-content'));
    };

    document.addEventListener('click', handlePagination, true);
    return () => {
      document.removeEventListener('click', handlePagination, true);
      window.clearTimeout(timer.current);
      animatedTarget.current?.classList.remove(MOTION_CLASS);
      animatedTarget.current = null;
    };
  }, [animate]);
}
