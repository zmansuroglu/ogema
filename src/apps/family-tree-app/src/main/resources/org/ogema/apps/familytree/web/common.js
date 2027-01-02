(function () {
	'use strict';

	var OTP_SUFFIX = (typeof otp_uri_ext === 'string' && otp_uri_ext) ? otp_uri_ext : '';

	function withOtp(url) {
		if (!OTP_SUFFIX) {
			return url;
		}
		return url + (url.indexOf('?') === -1 ? '?' : '&') + OTP_SUFFIX;
	}

	function queryParam(name) {
		var search = window.location.search || '';
		if (search.charAt(0) === '?') {
			search = search.substring(1);
		}
		if (!search) {
			return null;
		}
		var pairs = search.split('&');
		for (var i = 0; i < pairs.length; i++) {
			var pair = pairs[i];
			var equals = pair.indexOf('=');
			var key = equals >= 0 ? pair.substring(0, equals) : pair;
			if (decodeURIComponent(key) === name) {
				var value = equals >= 0 ? pair.substring(equals + 1) : '';
				try {
					return decodeURIComponent(value.replace(/\+/g, ' '));
				}
				catch (error) {
					return value;
				}
			}
		}
		return null;
	}

	function pageUrl(page, treeId) {
		if (!treeId) {
			return page;
		}
		return page + (page.indexOf('?') === -1 ? '?' : '&') + 'treeId=' + encodeURIComponent(treeId);
	}

	function fetchJson(url) {
		return fetch(withOtp(url), { cache: 'no-store' }).then(function (response) {
			return response.text().then(function (text) {
				var data = null;
				if (text) {
					try {
						data = JSON.parse(text);
					}
					catch (error) {
						data = null;
					}
				}
				if (!response.ok) {
					var message = data && data.error ? data.error : 'HTTP ' + response.status;
					throw new Error(message);
				}
				return data;
			});
		});
	}

	function loadTrees(apiBase) {
		return fetchJson(apiBase + '/trees');
	}

	function resolveTreeId(apiBase) {
		var fromUrl = queryParam('treeId');
		if (fromUrl) {
			return Promise.resolve(fromUrl);
		}
		return loadTrees(apiBase).then(function (data) {
			var trees = data && data.trees ? data.trees : [];
			var id = data && data.defaultTreeId ? data.defaultTreeId : (trees.length ? trees[0].id : null);
			if (!id) {
				throw new Error('Kein Stammbaum vorhanden');
			}
			try {
				var url = new URL(window.location.href);
				url.searchParams.set('treeId', id);
				window.history.replaceState(null, '', url.toString());
			}
			catch (error) {
				// ignore history failures
			}
			return id;
		});
	}

	function setupTreeSelector(selectorId, apiBase, currentTreeId, page) {
		var select = typeof selectorId === 'string' ? document.getElementById(selectorId) : selectorId;
		if (!select) {
			return Promise.resolve();
		}
		return loadTrees(apiBase).then(function (data) {
			var trees = data && data.trees ? data.trees : [];
			select.innerHTML = '';
			trees.forEach(function (tree) {
				var option = document.createElement('option');
				option.value = tree.id;
				option.textContent = tree.name || tree.id;
				select.appendChild(option);
			});
			if (currentTreeId) {
				select.value = currentTreeId;
			}
			select.addEventListener('change', function () {
				if (select.value) {
					window.location.href = pageUrl(page, select.value);
				}
			});
			return trees;
		});
	}

	function updateTreeLinks(treeId) {
		if (!treeId) {
			return;
		}
		var links = document.querySelectorAll('[data-tree-link]');
		for (var i = 0; i < links.length; i++) {
			var link = links[i];
			var href = link.getAttribute('href');
			if (!href || href.indexOf('treeId=') !== -1) {
				continue;
			}
			link.setAttribute('href', pageUrl(href, treeId));
		}
	}

	window.FamilyTreeUI = {
		withOtp: withOtp,
		queryParam: queryParam,
		pageUrl: pageUrl,
		fetchJson: fetchJson,
		loadTrees: loadTrees,
		resolveTreeId: resolveTreeId,
		setupTreeSelector: setupTreeSelector,
		updateTreeLinks: updateTreeLinks
	};
})();
