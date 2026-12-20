(() => {
  const journal = document.getElementById("journal");
  const dialog = journal.querySelector("dialog");
  const full = dialog.querySelector("img");

  for (const button of journal.querySelectorAll(".clippings button")) {
    button.addEventListener("click", () => {
      const preview = button.querySelector("img");
      full.src = preview.src;
      full.alt = preview.alt;
      dialog.showModal();
    });
  }
  dialog.addEventListener("click", event => {
    if (event.target === dialog) dialog.close();
  });
})();
