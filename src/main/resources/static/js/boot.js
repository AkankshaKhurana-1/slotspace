/* Runs before paint so CSS can style the page differently when scripting is on.
   Kept in its own file rather than inline, so the CSP needs no 'unsafe-inline'. */
document.documentElement.classList.add('js');
