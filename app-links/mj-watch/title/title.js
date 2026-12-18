(() => {
    const fragment = location.hash.slice(1);
    const fields = new URLSearchParams(fragment);
    const keys = [...fields.keys()];
    const title = fields.get('t')?.trim();
    const id = fields.get('id');
    const year = fields.get('y');
    const tmdb = id?.match(/^tmdb:(movie|tv):([0-9]{1,19})$/);
    const validTmdb = tmdb && BigInt(tmdb[2]) > 0n && BigInt(tmdb[2]) <= 9223372036854775807n;
    if (fragment.length > 8130 || keys.length !== new Set(keys).size ||
        keys.some(key => !['v', 't', 'id', 'y'].includes(key)) || fields.get('v') !== '1' ||
        !title || title.length > 256 || /[\x00-\x1f\x7f-\x9f]/.test(title) ||
        (id !== null && !validTmdb && !['demo:orbit', 'demo:series'].includes(id)) ||
        (year !== null && !/^[1-9][0-9]{0,3}$/.test(year))) {
        document.getElementById('intro').textContent = 'Ссылка недействительна.';
        return;
    }
    document.getElementById('title').textContent = year ? `${title} (${year})` : title;
    document.getElementById('intro').textContent = 'Откройте эту ссылку в MJWatch.';
    const open = document.getElementById('open');
    open.href = 'mjwatch://title/#' + fields.toString();
    open.hidden = false;
    if (validTmdb) {
        const info = document.getElementById('tmdb');
        info.href = `https://www.themoviedb.org/${tmdb[1]}/${tmdb[2]}`;
        info.hidden = false;
    }
})();
