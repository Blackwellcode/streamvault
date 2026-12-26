/* Copies a share link. Browsers only allow that on HTTPS or localhost, so on a
   plain http:// address in the home network the link is shown for copying. */
window.svCopyLink = async function (link, manualLabel) {
  try {
    await navigator.clipboard.writeText(link);
    return true;
  } catch (error) {
    console.info('Clipboard unavailable, showing the link instead:', error);
    window.prompt(manualLabel, link);
    return false;
  }
};
