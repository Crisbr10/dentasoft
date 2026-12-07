/**
 * Hands the file to the browser to save, then frees it: nothing of it stays in the page or in the
 * browser's storage, only in the file the user saves.
 */
export function download(file: Blob, name: string): void {
  const url = URL.createObjectURL(file);
  const link = document.createElement('a');
  link.href = url;
  link.download = name;
  link.click();
  // Freed once the click has been handled: some browsers read the URL after click() returns.
  setTimeout(() => URL.revokeObjectURL(url));
}
