<script lang="ts">
  import "../app.css";
  import { onMount } from "svelte";
  import { applyNightTheme, getNightAuto } from "$lib/night";

  let { children } = $props();

  // 夜间模式全局生效（v4.2 §4）：进应用先按偏好应用一次；自动切换开启时每分钟复核。
  onMount(() => {
    applyNightTheme();
    const timer = setInterval(() => {
      if (getNightAuto()) applyNightTheme();
    }, 60_000);
    return () => clearInterval(timer);
  });
</script>

{@render children()}
