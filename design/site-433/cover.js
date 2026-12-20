const limitMotion = navigator.hardwareConcurrency <= 2 || navigator.deviceMemory <= 2 ||
  navigator.connection?.saveData;
if (limitMotion) document.documentElement.classList.add('light-motion');

const menu = document.querySelector('header button');
const closeMenu = () => menu.setAttribute('aria-expanded', 'false');
menu.onclick = () => menu.setAttribute('aria-expanded', menu.getAttribute('aria-expanded') !== 'true');
document.addEventListener('click', event => {
  if (!menu.contains(event.target)) closeMenu();
});
document.addEventListener('keydown', event => {
  if (event.key === 'Escape' && menu.getAttribute('aria-expanded') === 'true') {
    closeMenu();
    menu.focus();
  }
});
document.addEventListener('focusin', event => {
  if (!event.target.closest('header')) closeMenu();
});
matchMedia('(max-width: 900px)').addEventListener('change', closeMenu);

const scene = document.querySelector('.scene');
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const pointer = matchMedia('(min-width: 901px) and (pointer: fine)');
function drift(event) {
  if (limitMotion || reduced.matches || !pointer.matches) return;
  scene.style.setProperty('--x', (event.clientX / innerWidth - .5) * 14 + 'px');
  scene.style.setProperty('--y', (event.clientY / innerHeight - .5) * 12 + 'px');
}
function reset() {
  scene.style.removeProperty('--x');
  scene.style.removeProperty('--y');
}
function travel() {
  if (limitMotion || reduced.matches) {
    scene.style.removeProperty('--travel');
    return;
  }
  const bottom = scene.getBoundingClientRect().bottom;
  const progress = (innerHeight * .9 - bottom) / (innerHeight * .7);
  scene.style.setProperty('--travel', Math.max(0, Math.min(1, progress)));
}
document.addEventListener('pointermove', drift);
document.addEventListener('pointerleave', reset);
pointer.addEventListener('change', reset);
reduced.addEventListener('change', () => {
  reset();
  travel();
});
window.addEventListener('scroll', travel, { passive: true });
window.addEventListener('resize', travel);
travel();
