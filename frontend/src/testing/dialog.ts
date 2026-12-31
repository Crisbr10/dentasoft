/** jsdom has the `<dialog>` element without its methods: these only keep how it is open. */
export function stubDialog(): void {
  Object.assign(HTMLDialogElement.prototype, {
    show(this: HTMLDialogElement) {
      this.setAttribute('open', '');
      this.dataset['way'] = 'beside';
    },
    showModal(this: HTMLDialogElement) {
      if (this.hasAttribute('open')) {
        throw new DOMException('It is already open', 'InvalidStateError');
      }
      this.setAttribute('open', '');
      this.dataset['way'] = 'over';
    },
    close(this: HTMLDialogElement) {
      this.removeAttribute('open');
      delete this.dataset['way'];
    },
  });
}
