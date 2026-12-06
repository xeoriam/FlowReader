<script lang="ts">
  import "../app.css";
  import { onMount } from "svelte";
  import { applyNightTheme, getNightAuto } from "$lib/night";
  import { sfx, type SfxId } from "$lib/sfx";
  import Splash from "$lib/Splash.svelte";

  let { children } = $props();

  // 开屏动画：每次冷启动显示约 1 秒，小猫浮现后左右拉开露出首页；点一下可跳过。
  let showSplash = $state(true);

  // 夜间模式全局生效（v4.2 §4）：进应用先按偏好应用一次；自动切换开启时每分钟复核。
  // v5?????????????????? click??? data-sfx ??????? none?
  function globalSfxHandler(e: MouseEvent) {
    const el = (e.target as HTMLElement | null)?.closest?.("button,[role='button']") as HTMLButtonElement | null;
    if (!el) return;
    if ((el as HTMLButtonElement).disabled) return;
    const flag = el.getAttribute("data-sfx");
    if (flag === "none") return;
    void sfx.play((flag as SfxId) ?? "click");
  }

  onMount(() => {
    applyNightTheme();
    // ???????? layout???/???/???????reader ????????
    document.addEventListener("click", globalSfxHandler, true);
    const timer = setInterval(() => {
      if (getNightAuto()) applyNightTheme();
    }, 60_000);
    return () => {
      document.removeEventListener("click", globalSfxHandler, true);
      clearInterval(timer);
    };
  });
</script>

{#if showSplash}
  <Splash onDone={() => (showSplash = false)} />
{/if}

{@render children()}
