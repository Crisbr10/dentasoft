// The shortcut of the search of the screen: patients in the application, guides in the Help. Only
// one of the two searches is ever on the screen.

/** Ctrl+K, or ⌘K on a Mac, for aria-keyshortcuts. */
export const SEARCH_SHORTCUT_KEYS = 'Control+K Meta+K';

/** Whether the keyboard of this device has ⌘ rather than Ctrl (a Mac, an iPad). */
export function isApplePlatform(): boolean {
  const browser = navigator as Navigator & { userAgentData?: { platform?: string } };
  return /mac|iphone|ipad|ipod/i.test(browser.userAgentData?.platform ?? browser.platform ?? '');
}

export function isSearchShortcut(event: KeyboardEvent): boolean {
  return (
    (event.ctrlKey || event.metaKey) &&
    !event.altKey &&
    !event.shiftKey &&
    event.key.toLowerCase() === 'k'
  );
}
