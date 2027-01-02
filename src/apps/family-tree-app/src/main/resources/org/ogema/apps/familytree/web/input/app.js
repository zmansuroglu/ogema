(function () {
	'use strict';

	var API = '../api';
	var OTP_SUFFIX = (typeof otp_uri_ext === 'string' && otp_uri_ext) ? otp_uri_ext : '';
	var treeId = null;
	var tree = { id: null, name: '', description: '', persons: [], parentChildRelations: [], partnerships: [] };
	var editingPersonId = null;
	var editingPersonImageFile = '';
	var statusTimers = {};

	function treeApi(path) {
		if (!treeId) {
			throw new Error('Kein Stammbaum ausgewählt');
		}
		return API + '/trees/' + encodeURIComponent(treeId) + path;
	}

	function withOtp(url) {
		if (!OTP_SUFFIX) {
			return url;
		}
		return url + (url.indexOf('?') === -1 ? '?' : '&') + OTP_SUFFIX;
	}

	function byId(id) {
		return document.getElementById(id);
	}

	function displayName(person) {
		if (!person) {
			return 'Unbenannt';
		}
		if (person.name) {
			return person.name;
		}
		var parts = [];
		if (person.title) {
			parts.push(person.title);
		}
		if (person.firstName) {
			parts.push(person.firstName);
		}
		if (person.lastName) {
			parts.push(person.lastName);
		}
		return parts.length ? parts.join(' ') : 'Unbenannt';
	}

	function formatPersonOption(person) {
		var text = displayName(person);
		if (person.nickname) {
			text += ' („' + person.nickname + '“)';
		}
		if (person.birthDate) {
			text += ' (*' + new Date(person.birthDate).getUTCFullYear() + ')';
		}
		if (person.deathDate) {
			text += ' (†' + new Date(person.deathDate).getUTCFullYear() + ')';
		}
		return text;
	}

	function setStatus(id, message, type) {
		var element = byId(id);
		if (!element) {
			return;
		}
		if (statusTimers[id]) {
			window.clearTimeout(statusTimers[id]);
			statusTimers[id] = null;
		}
		element.textContent = message || '';
		element.className = 'form-status' + (type ? ' ' + type : '');
		if (type === 'success' && message) {
			statusTimers[id] = window.setTimeout(function () {
				element.textContent = '';
				element.className = 'form-status';
			}, 6000);
		}
	}

	function setBusy(formId, busy) {
		var form = byId(formId);
		if (!form) {
			return;
		}
		var submit = form.querySelector('button[type="submit"]');
		if (submit) {
			if (busy) {
				submit.disabled = true;
			} else if (formId === 'relation-form' || formId === 'partnership-form') {
				submit.disabled = tree.persons.length < 2;
			} else {
				submit.disabled = false;
			}
		}
		form.classList.toggle('busy', busy);
	}

	function parseJsonResponse(response) {
		return response.text().then(function (text) {
			var data = null;
			if (text) {
				try {
					data = JSON.parse(text);
				} catch (e) {
					data = null;
				}
			}
			if (!response.ok) {
				var message = data && data.error ? data.error : 'HTTP ' + response.status;
				throw new Error(message);
			}
			return data;
		});
	}

	function postJson(path, payload) {
		return fetch(withOtp(treeApi(path)), {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(payload)
		}).then(parseJsonResponse);
	}

	function putJson(path, payload) {
		return fetch(withOtp(treeApi(path)), {
			method: 'PUT',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(payload)
		}).then(parseJsonResponse);
	}

	function uploadImage(file) {
		var url = treeApi('/images') + '?fileName=' + encodeURIComponent(file.name);
		return fetch(withOtp(url), {
			method: 'POST',
			headers: { 'Content-Type': file.type || 'application/octet-stream' },
			body: file
		}).then(parseJsonResponse);
	}

	function loadTree() {
		return fetch(withOtp(treeApi('/tree')), { cache: 'no-store' }).then(function (response) {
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
		}).then(function (data) {
			tree = {
				id: data.id || treeId,
				name: data.name || '',
				description: data.description || '',
				persons: data.persons || [],
				parentChildRelations: data.parentChildRelations || [],
				partnerships: data.partnerships || []
			};
			updateTreeHeader();
			updateView();
			return tree;
		});
	}

	function updateTreeHeader() {
		var title = byId('tree-title');
		if (title) {
			title.textContent = tree.name ? '– ' + tree.name : '';
		}
		if (tree.name) {
			document.title = 'Familienstammbaum – ' + tree.name;
		}
	}

	function getSortedPersons() {
		return tree.persons.slice().sort(function (a, b) {
			return displayName(a).localeCompare(displayName(b), 'de');
		});
	}

	function updateView() {
		byId('person-count').textContent = String(tree.persons.length);
		byId('relation-count').textContent = String(tree.parentChildRelations.length);
		byId('partnership-count').textContent = String(tree.partnerships.length);

		var sortedPersons = getSortedPersons();
		populateSelect(byId('relation-parent'), sortedPersons, '– bitte Person wählen –');
		populateSelect(byId('relation-child'), sortedPersons, '– bitte Person wählen –');
		populateSelect(byId('partnership-partner1'), sortedPersons, '– bitte Person wählen –');
		populateSelect(byId('partnership-partner2'), sortedPersons, '– bitte Person wählen –');
		renderPersonEditList(sortedPersons);

		var notEnoughPersons = sortedPersons.length < 2;
		updateSubmitState('relation-submit', notEnoughPersons, 'Mindestens zwei Personen erforderlich');
		updateSubmitState('partnership-submit', notEnoughPersons, 'Mindestens zwei Personen erforderlich');
	}

	function updateSubmitState(buttonId, disabled, reason) {
		var button = byId(buttonId);
		if (!button) {
			return;
		}
		button.disabled = disabled;
		button.title = disabled ? reason : '';
	}

	function populateSelect(select, persons, placeholder) {
		var previous = select.value;
		select.innerHTML = '';
		var placeholderOption = document.createElement('option');
		placeholderOption.value = '';
		placeholderOption.textContent = placeholder;
		select.appendChild(placeholderOption);

		persons.forEach(function (person) {
			var option = document.createElement('option');
			option.value = person.id;
			option.textContent = formatPersonOption(person);
			select.appendChild(option);
		});

		var stillExists = persons.some(function (person) {
			return person.id === previous;
		});
		select.value = stillExists ? previous : '';
	}

	function findPersonById(personId) {
		for (var i = 0; i < tree.persons.length; i++) {
			if (tree.persons[i].id === personId) {
				return tree.persons[i];
			}
		}
		return null;
	}

	function formatDateInput(value) {
		if (!value) {
			return '';
		}
		var date = new Date(Number(value));
		if (isNaN(date.getTime())) {
			return '';
		}
		return date.toISOString().slice(0, 10);
	}

	function setFieldValue(id, value) {
		var element = byId(id);
		if (element) {
			element.value = value == null ? '' : String(value);
		}
	}

	function updatePersonFormMode() {
		var editing = !!editingPersonId;
		byId('person-form-title').textContent = editing ? 'Person bearbeiten' : 'Person hinzufügen';
		byId('person-submit').textContent = editing ? 'Änderungen speichern' : 'Person hinzufügen';
		byId('person-cancel-edit').classList.toggle('hidden', !editing);
		var hasExistingImage = editing && !!editingPersonImageFile;
		byId('person-removeImage-row').classList.toggle('hidden', !hasExistingImage);
		byId('person-image-current').textContent = hasExistingImage
			? 'Aktuell: ' + editingPersonImageFile + ' (leer lassen, um das Bild zu behalten)'
			: '';
	}

	function fillPersonForm(person) {
		setFieldValue('person-title', person.title || '');
		setFieldValue('person-firstName', person.firstName || '');
		setFieldValue('person-lastName', person.lastName || '');
		setFieldValue('person-birthName', person.birthName || '');
		setFieldValue('person-nickname', person.nickname || '');
		setFieldValue('person-gender', person.gender != null ? person.gender : 0);
		setFieldValue('person-birthDate', formatDateInput(person.birthDate));
		setFieldValue('person-deathDate', formatDateInput(person.deathDate));
		setFieldValue('person-birthPlace', person.birthPlace || '');
		setFieldValue('person-deathPlace', person.deathPlace || '');
		setFieldValue('person-occupation', person.occupation || '');
		setFieldValue('person-notes', person.notes || '');
		setFieldValue('person-imageFile', '');
		byId('person-removeImage').checked = false;
	}

	function startEditPerson(personId) {
		var person = findPersonById(personId);
		if (!person) {
			setStatus('person-status', 'Person nicht gefunden.', 'error');
			return;
		}
		editingPersonId = person.id;
		editingPersonImageFile = person.imageFile || '';
		fillPersonForm(person);
		updatePersonFormMode();
		renderPersonEditList(getSortedPersons());
		setStatus('person-status', 'Bearbeite „' + displayName(person) + '“.', 'info');
		var card = byId('person-form-card');
		if (card && card.scrollIntoView) {
			card.scrollIntoView({ behavior: 'smooth', block: 'start' });
		}
	}

	function cancelEditPerson() {
		editingPersonId = null;
		editingPersonImageFile = '';
		var form = byId('person-form');
		if (form) {
			form.reset();
		}
		updatePersonFormMode();
		renderPersonEditList(getSortedPersons());
	}

	function renderPersonEditList(persons) {
		var container = byId('person-edit-list');
		if (!container) {
			return;
		}
		byId('person-edit-count').textContent = String(persons.length);
		container.innerHTML = '';
		if (!persons.length) {
			var empty = document.createElement('p');
			empty.className = 'tree-empty';
			empty.textContent = 'Noch keine Personen vorhanden.';
			container.appendChild(empty);
			return;
		}
		persons.forEach(function (person) {
			var row = document.createElement('div');
			row.className = 'person-row' + (person.id === editingPersonId ? ' editing' : '');
			var main = document.createElement('div');
			main.className = 'person-row-main';
			var name = document.createElement('strong');
			name.textContent = displayName(person);
			main.appendChild(name);
			var metaParts = [];
			if (person.title) {
				metaParts.push(person.title);
			}
			if (person.nickname) {
				metaParts.push('„' + person.nickname + '“');
			}
			if (person.birthDate) {
				metaParts.push('* ' + new Date(person.birthDate).getUTCFullYear());
			}
			if (person.deathDate) {
				metaParts.push('† ' + new Date(person.deathDate).getUTCFullYear());
			}
			if (metaParts.length) {
				var meta = document.createElement('span');
				meta.className = 'person-row-meta';
				meta.textContent = metaParts.join(' · ');
				main.appendChild(meta);
			}
			row.appendChild(main);
			var button = document.createElement('button');
			button.type = 'button';
			button.className = 'btn btn-secondary';
			button.textContent = person.id === editingPersonId ? 'Wird bearbeitet' : 'Bearbeiten';
			button.disabled = person.id === editingPersonId;
			button.addEventListener('click', function () {
				startEditPerson(person.id);
			});
			row.appendChild(button);
			container.appendChild(row);
		});
	}

	function personPayloadFromForm() {
		return {
			title: valueOf('person-title'),
			firstName: valueOf('person-firstName'),
			lastName: valueOf('person-lastName'),
			birthName: valueOf('person-birthName'),
			nickname: valueOf('person-nickname'),
			imageFile: '',
			gender: intValueOf('person-gender', 0),
			birthDate: valueOf('person-birthDate'),
			deathDate: valueOf('person-deathDate'),
			birthPlace: valueOf('person-birthPlace'),
			deathPlace: valueOf('person-deathPlace'),
			occupation: valueOf('person-occupation'),
			notes: valueOf('person-notes')
		};
	}

	function valueOf(id) {
		var element = byId(id);
		return element ? element.value.trim() : '';
	}

	function intValueOf(id, fallback) {
		var raw = valueOf(id);
		if (!raw) {
			return fallback;
		}
		var parsed = parseInt(raw, 10);
		return isNaN(parsed) ? fallback : parsed;
	}

	function handlePersonSubmit(event) {
		event.preventDefault();
		var firstName = valueOf('person-firstName');
		var lastName = valueOf('person-lastName');
		if (!firstName && !lastName) {
			setStatus('person-status', 'Bitte mindestens Vorname oder Nachname angeben.', 'error');
			return;
		}
		var payload = personPayloadFromForm();
		var editing = !!editingPersonId;
		var fileInput = byId('person-imageFile');
		var imageFile = fileInput && fileInput.files && fileInput.files.length ? fileInput.files[0] : null;
		var removeImage = byId('person-removeImage').checked;
		setBusy('person-form', true);
		var uploadPromise;
		if (imageFile) {
			setStatus('person-status', 'Lade Bild hoch …', 'info');
			uploadPromise = uploadImage(imageFile);
		}
		else {
			setStatus('person-status', editing ? 'Speichere Änderungen …' : 'Speichere Person …', 'info');
			uploadPromise = Promise.resolve(null);
		}
		uploadPromise.then(function (uploaded) {
			if (uploaded && uploaded.fileName) {
				payload.imageFile = uploaded.fileName;
			}
			else if (editing) {
				payload.imageFile = removeImage ? '' : editingPersonImageFile;
			}
			if (imageFile) {
				setStatus('person-status', editing ? 'Speichere Änderungen …' : 'Speichere Person …', 'info');
			}
			if (editing) {
				return putJson('/persons/' + editingPersonId, payload);
			}
			return postJson('/persons', payload);
		}).then(function (saved) {
			if (editing) {
				setStatus('person-status', 'Person „' + displayName(saved) + '“ wurde aktualisiert.', 'success');
				cancelEditPerson();
			}
			else {
				setStatus('person-status', 'Person „' + displayName(saved) + '“ wurde angelegt.', 'success');
				byId('person-form').reset();
			}
			return loadTree();
		}).catch(function (error) {
			setStatus('person-status', 'Fehler: ' + error.message, 'error');
		}).then(function () {
			setBusy('person-form', false);
		});
	}

	function handleRelationSubmit(event) {
		event.preventDefault();
		var parent = valueOf('relation-parent');
		var child = valueOf('relation-child');
		if (!parent || !child) {
			setStatus('relation-status', 'Bitte Elternteil und Kind auswählen.', 'error');
			return;
		}
		if (parent === child) {
			setStatus('relation-status', 'Elternteil und Kind müssen verschieden sein.', 'error');
			return;
		}
		var payload = {
			parent: parent,
			child: child,
			relationType: intValueOf('relation-type', 0),
			startDate: valueOf('relation-startDate'),
			notes: valueOf('relation-notes')
		};
		setBusy('relation-form', true);
		setStatus('relation-status', 'Speichere Beziehung …', 'info');
		postJson('/parent-child', payload).then(function () {
			setStatus('relation-status', 'Eltern-Kind-Beziehung wurde angelegt.', 'success');
			byId('relation-form').reset();
			return loadTree();
		}).catch(function (error) {
			setStatus('relation-status', 'Fehler: ' + error.message, 'error');
		}).then(function () {
			setBusy('relation-form', false);
		});
	}

	function handlePartnershipSubmit(event) {
		event.preventDefault();
		var partner1 = valueOf('partnership-partner1');
		var partner2 = valueOf('partnership-partner2');
		if (!partner1 || !partner2) {
			setStatus('partnership-status', 'Bitte beide Partner auswählen.', 'error');
			return;
		}
		if (partner1 === partner2) {
			setStatus('partnership-status', 'Die Partner müssen verschieden sein.', 'error');
			return;
		}
		var payload = {
			partner1: partner1,
			partner2: partner2,
			status: intValueOf('partnership-status', 0),
			startDate: valueOf('partnership-startDate'),
			endDate: valueOf('partnership-endDate'),
			place: valueOf('partnership-place'),
			notes: valueOf('partnership-notes')
		};
		setBusy('partnership-form', true);
		setStatus('partnership-status', 'Speichere Partnerschaft …', 'info');
		postJson('/partnerships', payload).then(function () {
			setStatus('partnership-status', 'Partnerschaft wurde angelegt.', 'success');
			byId('partnership-form').reset();
			return loadTree();
		}).catch(function (error) {
			setStatus('partnership-status', 'Fehler: ' + error.message, 'error');
		}).then(function () {
			setBusy('partnership-form', false);
		});
	}

	function showLoadError(error) {
		setStatus('person-status', 'Stammbaum konnte nicht geladen werden: ' + error.message, 'error');
		setStatus('relation-status', 'Stammbaum konnte nicht geladen werden.', 'error');
		setStatus('partnership-status', 'Stammbaum konnte nicht geladen werden.', 'error');
		var editList = byId('person-edit-list');
		if (editList) {
			editList.innerHTML = '<p class="tree-empty error">Personen konnten nicht geladen werden.</p>';
		}
	}

	function init() {
		return FamilyTreeUI.resolveTreeId(API).then(function (resolved) {
			treeId = resolved;
			FamilyTreeUI.updateTreeLinks(treeId);
			return FamilyTreeUI.setupTreeSelector('tree-selector', API, treeId, 'index.html');
		}).then(function () {
			return loadTree();
		}).catch(showLoadError);
	}

	byId('person-form').addEventListener('submit', handlePersonSubmit);
	byId('person-cancel-edit').addEventListener('click', function () {
		cancelEditPerson();
		setStatus('person-status', '', '');
	});
	byId('person-reset').addEventListener('click', function (event) {
		if (editingPersonId) {
			event.preventDefault();
			cancelEditPerson();
			setStatus('person-status', '', '');
		}
	});
	byId('relation-form').addEventListener('submit', handleRelationSubmit);
	byId('partnership-form').addEventListener('submit', handlePartnershipSubmit);

	updatePersonFormMode();
	init();
})();
