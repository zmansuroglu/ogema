(function () {
	'use strict';

	var API = 'api';

	function byId(id) {
		return document.getElementById(id);
	}

	function setStatus(id, message, type) {
		var element = byId(id);
		if (!element) {
			return;
		}
		element.textContent = message || '';
		element.className = 'form-status' + (type ? ' ' + type : '');
	}

	function requestJson(path, options) {
		var opts = options || {};
		opts.headers = opts.headers || {};
		if (opts.body && !opts.headers['Content-Type']) {
			opts.headers['Content-Type'] = 'application/json';
		}
		return fetch(FamilyTreeUI.withOtp(API + path), opts).then(function (response) {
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

	function loadTreeList() {
		var container = byId('tree-list');
		container.innerHTML = '';
		var loading = document.createElement('p');
		loading.className = 'tree-empty';
		loading.textContent = 'Lade Stammbäume …';
		container.appendChild(loading);
		return FamilyTreeUI.loadTrees(API).then(function (data) {
			container.innerHTML = '';
			var trees = data && data.trees ? data.trees : [];
			var defaultTreeId = data ? data.defaultTreeId : null;
			if (!trees.length) {
				var empty = document.createElement('p');
				empty.className = 'tree-empty';
				empty.textContent = 'Noch keine Stammbäume vorhanden. Lege unten einen neuen Stammbaum an.';
				container.appendChild(empty);
				return;
			}
			trees.forEach(function (tree) {
				container.appendChild(renderTreeCard(tree, defaultTreeId));
			});
		}).catch(function (error) {
			container.innerHTML = '';
			var message = document.createElement('p');
			message.className = 'tree-empty error';
			message.textContent = 'Stammbäume konnten nicht geladen werden: ' + error.message;
			container.appendChild(message);
		});
	}

	function renderTreeCard(tree, defaultTreeId) {
		var card = document.createElement('div');
		card.className = 'tree-card';
		card.setAttribute('data-tree-id', tree.id);

		var main = document.createElement('div');
		main.className = 'tree-card-main';

		var title = document.createElement('h3');
		title.textContent = tree.name || tree.id;
		if (tree.id === defaultTreeId) {
			var badge = document.createElement('span');
			badge.className = 'tree-badge';
			badge.textContent = 'Standard';
			title.appendChild(badge);
		}
		main.appendChild(title);

		if (tree.description) {
			var description = document.createElement('p');
			description.className = 'tree-card-description';
			description.textContent = tree.description;
			main.appendChild(description);
		}

		var meta = document.createElement('p');
		meta.className = 'tree-card-meta';
		meta.textContent = 'Personen: ' + (tree.personCount || 0)
			+ ' · Beziehungen: ' + (tree.relationCount || 0)
			+ ' · Partnerschaften: ' + (tree.partnershipCount || 0);
		main.appendChild(meta);
		card.appendChild(main);

		var actions = document.createElement('div');
		actions.className = 'tree-card-actions';

		var inputLink = document.createElement('a');
		inputLink.className = 'btn btn-primary';
		inputLink.href = FamilyTreeUI.pageUrl('input/index.html', tree.id);
		inputLink.textContent = 'Eingabe';
		actions.appendChild(inputLink);

		var liveLink = document.createElement('a');
		liveLink.className = 'btn btn-secondary';
		liveLink.href = FamilyTreeUI.pageUrl('live/index.html', tree.id);
		liveLink.textContent = 'Live-Ansicht';
		actions.appendChild(liveLink);

		var renameButton = document.createElement('button');
		renameButton.type = 'button';
		renameButton.className = 'btn btn-secondary';
		renameButton.textContent = 'Umbenennen';
		renameButton.addEventListener('click', function () {
			renameTree(tree);
		});
		actions.appendChild(renameButton);

		var deleteButton = document.createElement('button');
		deleteButton.type = 'button';
		deleteButton.className = 'btn btn-secondary';
		deleteButton.textContent = 'Löschen';
		deleteButton.addEventListener('click', function () {
			deleteTree(tree);
		});
		actions.appendChild(deleteButton);

		card.appendChild(actions);
		return card;
	}

	function renameTree(tree) {
		var newName = window.prompt('Neuer Name für „' + (tree.name || tree.id) + '“:', tree.name || '');
		if (newName === null) {
			return;
		}
		newName = newName.trim();
		if (!newName) {
			setStatus('tree-list-status', 'Der Name darf nicht leer sein.', 'error');
			return;
		}
		var newDescription = window.prompt('Beschreibung (optional):', tree.description || '');
		if (newDescription === null) {
			return;
		}
		setStatus('tree-list-status', 'Speichere Änderung …', 'info');
		requestJson('/trees/' + encodeURIComponent(tree.id), {
			method: 'PUT',
			body: JSON.stringify({ name: newName, description: newDescription.trim() })
		}).then(function () {
			setStatus('tree-list-status', 'Stammbaum wurde umbenannt.', 'success');
			return loadTreeList();
		}).catch(function (error) {
			setStatus('tree-list-status', 'Fehler: ' + error.message, 'error');
		});
	}

	function deleteTree(tree) {
		var name = tree.name || tree.id;
		if (!window.confirm('Stammbaum „' + name + '“ mit allen Personen, Beziehungen und Bildern wirklich löschen?')) {
			return;
		}
		setStatus('tree-list-status', 'Lösche Stammbaum …', 'info');
		requestJson('/trees/' + encodeURIComponent(tree.id), {
			method: 'DELETE'
		}).then(function () {
			setStatus('tree-list-status', 'Stammbaum wurde gelöscht.', 'success');
			return loadTreeList();
		}).catch(function (error) {
			setStatus('tree-list-status', 'Fehler: ' + error.message, 'error');
		});
	}

	function handleCreateSubmit(event) {
		event.preventDefault();
		var name = byId('tree-name').value.trim();
		var description = byId('tree-description').value.trim();
		if (!name) {
			setStatus('create-tree-status', 'Bitte einen Namen angeben.', 'error');
			return;
		}
		var submit = byId('create-tree-submit');
		submit.disabled = true;
		setStatus('create-tree-status', 'Lege Stammbaum an …', 'info');
		requestJson('/trees', {
			method: 'POST',
			body: JSON.stringify({ name: name, description: description })
		}).then(function (created) {
			setStatus('create-tree-status', 'Stammbaum „' + (created.name || created.id) + '“ wurde angelegt.', 'success');
			byId('create-tree-form').reset();
			return loadTreeList();
		}).catch(function (error) {
			setStatus('create-tree-status', 'Fehler: ' + error.message, 'error');
		}).then(function () {
			submit.disabled = false;
		});
	}

	byId('create-tree-form').addEventListener('submit', handleCreateSubmit);
	loadTreeList();
})();
