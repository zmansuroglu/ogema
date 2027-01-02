(function () {
	'use strict';

	var API = '../api';
	var OTP_SUFFIX = (typeof otp_uri_ext === 'string' && otp_uri_ext) ? otp_uri_ext : '';
	var treeId = null;
	var tree = { id: null, name: '', description: '', persons: [], parentChildRelations: [], partnerships: [] };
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

	function updateView() {
		byId('person-count').textContent = String(tree.persons.length);
		byId('relation-count').textContent = String(tree.parentChildRelations.length);
		byId('partnership-count').textContent = String(tree.partnerships.length);

		var sortedPersons = tree.persons.slice().sort(function (a, b) {
			return displayName(a).localeCompare(displayName(b), 'de');
		});

		populateSelect(byId('relation-parent'), sortedPersons, '– bitte Person wählen –');
		populateSelect(byId('relation-child'), sortedPersons, '– bitte Person wählen –');
		populateSelect(byId('partnership-partner1'), sortedPersons, '– bitte Person wählen –');
		populateSelect(byId('partnership-partner2'), sortedPersons, '– bitte Person wählen –');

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
		var payload = {
			firstName: firstName,
			lastName: lastName,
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
		var fileInput = byId('person-imageFile');
		var imageFile = fileInput && fileInput.files && fileInput.files.length ? fileInput.files[0] : null;
		setBusy('person-form', true);
		var uploadPromise;
		if (imageFile) {
			setStatus('person-status', 'Lade Bild hoch …', 'info');
			uploadPromise = uploadImage(imageFile);
		}
		else {
			setStatus('person-status', 'Speichere Person …', 'info');
			uploadPromise = Promise.resolve(null);
		}
		uploadPromise.then(function (uploaded) {
			if (uploaded && uploaded.fileName) {
				payload.imageFile = uploaded.fileName;
			}
			if (imageFile) {
				setStatus('person-status', 'Speichere Person …', 'info');
			}
			return postJson('/persons', payload);
		}).then(function (created) {
			setStatus('person-status', 'Person „' + displayName(created) + '“ wurde angelegt.', 'success');
			byId('person-form').reset();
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
	byId('relation-form').addEventListener('submit', handleRelationSubmit);
	byId('partnership-form').addEventListener('submit', handlePartnershipSubmit);

	init();
})();
