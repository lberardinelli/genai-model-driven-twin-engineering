// SPDX-License-Identifier: Apache-2.0
// Plays every video marked data-autoplay while it is on screen, muted and in a loop, and pauses it
// when it leaves. Nothing starts by itself when the system asks for reduced motion: the poster stays.
{
  const videos = document.querySelectorAll("video[data-autoplay]");
  if (videos.length && !matchMedia("(prefers-reduced-motion: reduce)").matches && "IntersectionObserver" in window) {
    const watcher = new IntersectionObserver(entries => {
      for (const e of entries) {
        if (e.isIntersecting) e.target.play().catch(() => {});
        else e.target.pause();
      }
    }, { threshold: 0.5 });
    videos.forEach(v => { v.muted = true; watcher.observe(v); });
  }
}
