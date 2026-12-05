(() => {
    const picker = document.querySelector('#task-template');
    const timeInput = document.querySelector('#task-template-time');
    const promptInput = document.querySelector('#task-template-prompt');
    const description = document.querySelector('#task-template-description');
    const dayInputs = picker.closest('details').querySelectorAll('input[name="days"]');

    picker.addEventListener('change', () => {
        const option = picker.selectedOptions[0];
        timeInput.value = option?.dataset.time ?? '';
        promptInput.value = option?.dataset.prompt ?? '';
        description.textContent = option?.dataset.description ?? '';
        const days = (option?.dataset.days ?? '').split(',');
        for (const input of dayInputs) {
            input.checked = days.includes(input.value);
        }
    });
})();
