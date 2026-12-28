// SPDX-License-Identifier: Apache-2.0
// Plays every video marked data-autoplay while it is on screen, muted and in a loop, and pauses it
// when it leaves. When the system asks for reduced motion nothing starts by itself: a large play
// button on the poster invites the visitor to start the video.
{
  const videos = document.querySelectorAll("video[data-autoplay]");
  const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;
  if (reduced) {
    for (const v of videos) {
      const box = document.createElement("div");
      box.className = "playbox";
      v.replaceWith(box);
      box.append(v);
      const call = document.createElement("button");
      call.type = "button";
      call.className = "playcall";
      call.textContent = "▶ " + (v.dataset.playLabel || "Play the video");
      call.addEventListener("click", () => { v.play().catch(() => {}); });
      v.addEventListener("play", () => call.remove());
      box.append(call);
    }
  } else if (videos.length && "IntersectionObserver" in window) {
    const watcher = new IntersectionObserver(entries => {
      for (const e of entries) {
        if (e.isIntersecting) e.target.play().catch(() => {});
        else e.target.pause();
      }
    }, { threshold: 0.5 });
    videos.forEach(v => { v.muted = true; watcher.observe(v); });
  }
}
