(() => {
    "use strict";

    const input = document.getElementById("skill-filter");
    const grid = document.getElementById("skill-grid");
    const empty = document.getElementById("skill-filter-empty");
    if (!input || !grid) {
        return;
    }

    input.addEventListener("input", () => {
        const query = input.value.trim().toLowerCase();
        let shown = 0;
        for (const card of grid.children) {
            const haystack = [card.querySelector(".skill-name"), card.querySelector(".skill-desc")]
                .map((node) => node.textContent)
                .join(" ")
                .toLowerCase();
            const match = haystack.includes(query);
            card.hidden = !match;
            if (match) {
                shown++;
            }
        }
        if (empty) {
            empty.hidden = shown > 0;
        }
    });
})();
