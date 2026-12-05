<script lang="ts">
  import { ICON_PATHS, type IconName } from "$lib/icons";

  interface Props {
    name: IconName;
    size?: number;
    label?: string;
  }
  let { name, size = 20, label }: Props = $props();
</script>

<svg
  viewBox="0 0 24 24"
  width={size}
  height={size}
  fill="none"
  stroke="currentColor"
  stroke-width="1.5"
  stroke-linecap="round"
  stroke-linejoin="round"
  aria-hidden={label ? undefined : "true"}
  aria-label={label}
  role={label ? "img" : undefined}
>
  {@html ICON_PATHS[name]}
</svg>
