import React from 'react';
import {describe, it, expect, vi, afterEach} from 'vitest';
import {act, render, screen} from '@testing-library/react';
import {MemoryRouter, Route, useHistory} from 'react-router-dom';
import PropTypes from 'prop-types';
import {useLeavePrompt} from './useLeavePrompt';

let history;

const Probe = ({isChanged}) => {
    history = useHistory();
    const prompt = useLeavePrompt(isChanged);
    return (
        <div>
            <span data-testid="asking">{String(prompt.isAsking)}</span>
            <button type="button" onClick={prompt.stay}>stay</button>
            <button type="button" onClick={prompt.leave}>leave</button>
        </div>
    );
};

Probe.propTypes = {isChanged: PropTypes.bool.isRequired};

const renderProbe = isChanged => {
    let location;
    render(
        <MemoryRouter initialEntries={['/administration/sudo']}>
            <Probe isChanged={isChanged}/>
            <Route render={props => {
                location = props.location;
                return null;
            }}/>
        </MemoryRouter>
    );
    return {path: () => location.pathname};
};

afterEach(() => vi.restoreAllMocks());

describe('useLeavePrompt', () => {
    it('lets the user move freely while nothing changed', () => {
        const {path} = renderProbe(false);

        act(() => history.push('/administration/users'));

        expect(path()).toBe('/administration/users');
        expect(screen.getByTestId('asking')).toHaveTextContent('false');
    });

    it('holds a move while the form has changes, until the user chooses to stay', () => {
        const {path} = renderProbe(true);

        act(() => history.push('/administration/users'));
        expect(path()).toBe('/administration/sudo');
        expect(screen.getByTestId('asking')).toHaveTextContent('true');

        act(() => screen.getByText('stay').click());
        expect(path()).toBe('/administration/sudo');
        expect(screen.getByTestId('asking')).toHaveTextContent('false');
    });

    it('goes where the user wanted when they choose to leave', () => {
        const {path} = renderProbe(true);

        act(() => history.push('/administration/users'));
        act(() => screen.getByText('leave').click());

        expect(path()).toBe('/administration/users');
    });

    it('asks the browser to confirm a reload or a close while the form has changes', () => {
        const add = vi.spyOn(window, 'addEventListener');
        renderProbe(true);

        expect(add).toHaveBeenCalledWith('beforeunload', expect.any(Function));
        const event = new Event('beforeunload', {cancelable: true});
        window.dispatchEvent(event);
        expect(event.defaultPrevented).toBe(true);
    });
});
